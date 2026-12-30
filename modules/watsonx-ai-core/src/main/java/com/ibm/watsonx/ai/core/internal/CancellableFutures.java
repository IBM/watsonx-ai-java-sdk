/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.core.internal;

import static java.util.Objects.nonNull;
import static java.util.Objects.requireNonNull;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.slf4j.LoggerFactory;

/**
 * Internal future composition for operations that own their source future. Shared source operations must not use cancellation propagation.
 * <p>
 * This class is not part of the supported public SDK API.
 */
public final class CancellableFutures {

    private CancellableFutures() {}

    /**
     * Maps the source future and propagates caller cancellation to it.
     *
     * @param source the owned source future
     * @param mapper the result mapping
     * @param <T> the source result type
     * @param <R> the mapped result type
     * @return the mapped future
     */
    public static <T, R> CompletableFuture<R> thenApply(CompletableFuture<T> source, Function<? super T, ? extends R> mapper) {
        return propagateCancellation(source.thenApply(mapper), () -> source.cancel(true));
    }

    /**
     * Maps the source future on the supplied executor and propagates caller cancellation to the source.
     *
     * @param source the owned source future
     * @param mapper the result mapping
     * @param executor the executor used for the mapping
     * @param <T> the source result type
     * @param <R> the mapped result type
     * @return the mapped future
     */
    public static <T, R> CompletableFuture<R> thenApplyAsync(CompletableFuture<T> source, Function<? super T, ? extends R> mapper,
        Executor executor) {
        return propagateCancellation(source.thenApplyAsync(mapper, executor), () -> source.cancel(true));
    }

    /**
     * Composes two owned futures and propagates cancellation to the active stage.
     *
     * @param source the first owned future
     * @param mapper starts the second owned future
     * @param <T> the first result type
     * @param <R> the final result type
     * @return the composed future
     */
    public static <T, R> CompletableFuture<R> thenCompose(CompletableFuture<T> source,
        Function<? super T, ? extends CompletableFuture<R>> mapper) {
        var next = new AtomicReference<CompletableFuture<R>>();
        var cancelled = CompletableFuture.<R>completedFuture(null);
        var response = source.thenCompose(value -> {
            var future = mapper.apply(value);
            if (!next.compareAndSet(null, future))
                future.cancel(true);
            return future;
        });
        return propagateCancellation(response, () -> {
            var active = next.getAndSet(cancelled);
            try {
                if (nonNull(active))
                    active.cancel(true);
            } finally {
                source.cancel(true);
            }
        });
    }

    private static <T> CompletableFuture<T> propagateCancellation(CompletableFuture<T> operation, Runnable action) {
        if (operation.isDone())
            return operation;

        var response = new CancellableFuture<T>();
        response.onCancellation(() -> {
            try {
                operation.cancel(true);
            } finally {
                action.run();
            }
        });
        operation.whenComplete((result, error) -> {
            if (error == null)
                response.complete(result);
            else
                response.completeExceptionally(error);
        });
        return response;
    }

    /**
     * A future with one internal cancellation action. Cancellation claims completion before running that action, so any error reported by the
     * cancelled operation cannot override the outcome. Caller continuations run after the action.
     *
     * @param <T> the result type
     */
    public static final class CancellableFuture<T> extends CompletableFuture<T> {

        private static final Object COMPLETED = new Object();
        private static final Object CANCELLED = new Object();
        private final AtomicReference<Object> state = new AtomicReference<>();

        /**
         * Registers the operation's cancellation action. If cancellation already started, the action runs immediately.
         *
         * @param action the operation cleanup to run on cancellation
         */
        public void onCancellation(Runnable action) {
            requireNonNull(action, "The cancellation action cannot be null");
            if (!state.compareAndSet(null, action) && state.get() == CANCELLED)
                runCleanup(action);
        }

        @Override
        public boolean complete(T value) {
            return claimCompletion(COMPLETED) != COMPLETED && super.complete(value);
        }

        @Override
        public boolean completeExceptionally(Throwable error) {
            requireNonNull(error);
            if (!(error instanceof CancellationException))
                return claimCompletion(COMPLETED) != COMPLETED && super.completeExceptionally(error);

            var action = claimCompletion(CANCELLED);
            if (action == COMPLETED)
                return false;
            runCleanup(action);
            return super.completeExceptionally(error);
        }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            var action = claimCompletion(CANCELLED);
            // A concurrent or reentrant call can report success once cancellation has been published.
            if (action == COMPLETED)
                return isCancelled();
            runCleanup(action);
            return super.cancel(mayInterruptIfRunning);
        }

        private Object claimCompletion(Object outcome) {
            while (true) {
                var action = state.get();
                if (action == COMPLETED || action == CANCELLED || isDone())
                    return COMPLETED;
                if (state.compareAndSet(action, outcome))
                    return action;
            }
        }

        private static void runCleanup(Object pendingAction) {
            if (!(pendingAction instanceof Runnable action))
                return;
            try {
                action.run();
            } catch (Throwable failure) {
                LoggerFactory.getLogger(CancellableFuture.class).warn("Cancellation cleanup failed ({})", failure.getClass().getSimpleName());
            }
        }
    }
}
