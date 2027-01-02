/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.core.http;

import static java.util.Objects.isNull;
import static java.util.Objects.nonNull;
import java.net.http.HttpResponse.BodyHandler;
import java.net.http.HttpResponse.BodySubscriber;
import java.net.http.HttpResponse.ResponseInfo;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.Flow.Subscription;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import com.ibm.watsonx.ai.core.provider.ExecutorProvider;

/**
 * Bounds the pause between body deliveries while the downstream subscriber is ready to receive data.
 */
final class ReadTimeoutBodyHandler<T> implements BodyHandler<T> {

    private final BodyHandler<T> handler;
    private final long timeoutMillis;
    private final Executor timeoutExecutor;
    private volatile TimedSubscriber<T> active;
    private volatile boolean cancelled;

    ReadTimeoutBodyHandler(BodyHandler<T> handler, long timeoutMillis) {
        this(handler, timeoutMillis, task -> ExecutorProvider.ioExecutor().execute(task));
    }

    ReadTimeoutBodyHandler(BodyHandler<T> handler, long timeoutMillis, Executor timeoutExecutor) {
        this.handler = handler;
        this.timeoutMillis = timeoutMillis;
        this.timeoutExecutor = timeoutExecutor;
    }

    @Override
    public BodySubscriber<T> apply(ResponseInfo responseInfo) {
        var subscriber = new TimedSubscriber<>(handler.apply(responseInfo), timeoutMillis, timeoutExecutor);
        active = subscriber;
        if (cancelled)
            subscriber.cancel();
        return subscriber;
    }

    void cancel() {
        cancelled = true;
        var subscriber = active;
        if (nonNull(subscriber))
            subscriber.cancel();
    }

    private static final class Timer {
        private static final ScheduledThreadPoolExecutor EXECUTOR = createExecutor();

        private static ScheduledThreadPoolExecutor createExecutor() {
            var executor = new ScheduledThreadPoolExecutor(1, task -> {
                var thread = new Thread(task, "watsonx-http-read-timeout");
                thread.setDaemon(true);
                return thread;
            });
            executor.setRemoveOnCancelPolicy(true);
            return executor;
        }
    }

    private static final class TimedSubscriber<T> implements BodySubscriber<T>, Subscription {
        private final BodySubscriber<T> delegate;
        private final long timeoutMillis;
        private final Executor timeoutExecutor;
        private final Object lock = new Object();
        private Subscription upstream;
        private boolean terminated;
        private long demand;
        private int deliveries;
        private long timerGeneration;
        private ScheduledFuture<?> timer;

        private TimedSubscriber(BodySubscriber<T> delegate, long timeoutMillis, Executor timeoutExecutor) {
            this.delegate = delegate;
            this.timeoutMillis = timeoutMillis;
            this.timeoutExecutor = timeoutExecutor;
        }

        @Override
        public CompletionStage<T> getBody() {
            return delegate.getBody();
        }

        @Override
        public void onSubscribe(Subscription subscription) {
            boolean accepted;
            synchronized (lock) {
                accepted = !terminated && isNull(upstream);
                if (accepted) {
                    upstream = subscription;
                    deliveries++;
                }
            }
            if (!accepted) {
                subscription.cancel();
                return;
            }

            try {
                delegate.onSubscribe(this);
            } catch (RuntimeException | Error failure) {
                cancel();
                throw failure;
            } finally {
                afterDelivery();
            }
        }

        @Override
        public void request(long count) {
            Subscription subscription;
            synchronized (lock) {
                if (terminated)
                    return;

                subscription = upstream;
                if (count > 0) {
                    demand = count > Long.MAX_VALUE - demand ? Long.MAX_VALUE : demand + count;
                    armTimer();
                }
            }
            subscription.request(count);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            synchronized (lock) {
                if (terminated)
                    return;

                if (demand > 0 && demand < Long.MAX_VALUE)
                    demand--;
                deliveries++;
                clearTimer();
            }

            try {
                delegate.onNext(buffers);
            } catch (RuntimeException | Error failure) {
                cancel();
                throw failure;
            } finally {
                afterDelivery();
            }
        }

        @Override
        public void onError(Throwable error) {
            if (terminate())
                delegate.onError(error);
        }

        @Override
        public void onComplete() {
            if (terminate())
                delegate.onComplete();
        }

        @Override
        public void cancel() {
            Subscription subscription;
            synchronized (lock) {
                terminate();
                subscription = upstream;
                upstream = null;
            }
            if (nonNull(subscription))
                subscription.cancel();
        }

        private boolean terminate() {
            synchronized (lock) {
                if (terminated)
                    return false;
                terminated = true;
                clearTimer();
                return true;
            }
        }

        private void afterDelivery() {
            synchronized (lock) {
                deliveries--;
                armTimer();
            }
        }

        // Called under lock. Repeated request() calls add demand without extending the current deadline.
        private void armTimer() {
            if (terminated || deliveries != 0 || demand == 0 || nonNull(timer))
                return;

            long generation = ++timerGeneration;
            timer = Timer.EXECUTOR.schedule(() -> expire(generation), timeoutMillis, TimeUnit.MILLISECONDS);
        }

        private void clearTimer() {
            if (nonNull(timer)) {
                timer.cancel(false);
                timer = null;
            }
        }

        private void expire(long generation) {
            synchronized (lock) {
                if (isNull(timer) || timerGeneration != generation || !terminate())
                    return;
            }

            // Claim termination before dispatch so no further publisher callbacks race with the timeout notification.
            try {
                timeoutExecutor.execute(this::signalTimeout);
            } catch (RejectedExecutionException rejected) {
                signalTimeout();
            }
        }

        private void signalTimeout() {
            synchronized (lock) {
                if (isNull(upstream))
                    return;
            }
            try {
                delegate.onError(new HttpTimeoutException("No HTTP response body data received within " + timeoutMillis + " ms"));
            } finally {
                cancel();
            }
        }
    }
}
