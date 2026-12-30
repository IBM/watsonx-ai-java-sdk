/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.core.internal;

import static java.util.Objects.nonNull;
import static java.util.Objects.requireNonNull;
import static java.util.concurrent.CompletableFuture.completedFuture;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Coordinates token caching and acquisition without sharing ownership of the acquisition future with callers.
 * <p>
 * This class is not part of the supported public SDK API.
 *
 * @param <T> the cached token response type
 */
public final class SharedTokenCache<T> {
    private final Predicate<T> expired;
    private final Supplier<CompletableFuture<T>> acquire;
    private final long timeoutNanos;
    private final Object lock = new Object();
    private volatile State<T> state = new State<>(null, null);

    /**
     * Creates a cache whose synchronous and asynchronous callers share the same asynchronous acquisition.
     *
     * @param expired determines whether the cached token is expired, including an empty cache represented by {@code null}
     * @param acquire starts an asynchronous token acquisition
     */
    public SharedTokenCache(Predicate<T> expired, Supplier<CompletableFuture<T>> acquire) {
        this(expired, acquire, Duration.ofSeconds(60));
    }

    /**
     * Creates a cache with a deadline shared by all callers waiting for the same acquisition.
     *
     * @param expired determines whether the cached token is expired, including an empty cache represented by {@code null}
     * @param acquire starts an asynchronous token acquisition
     * @param timeout maximum duration of each shared acquisition
     */
    public SharedTokenCache(Predicate<T> expired, Supplier<CompletableFuture<T>> acquire, Duration timeout) {
        this.expired = requireNonNull(expired);
        this.acquire = requireNonNull(acquire);
        timeoutNanos = TimeUnit.NANOSECONDS.convert(requireNonNull(timeout));
        if (timeoutNanos <= 0)
            throw new IllegalArgumentException("The token acquisition timeout must be positive");
    }

    /**
     * Waits for a token without transferring interruption or cancellation to the shared acquisition.
     *
     * @return the cached or acquired token
     */
    public T token() {
        var current = state;
        if (nonNull(current.token()) && current.waiters() == null && !expired.test(current.token()))
            return current.token();

        var waiting = tokenAsync();
        try {
            return waiting.get();
        } catch (InterruptedException e) {
            waiting.cancel(false);
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        } catch (ExecutionException e) {
            var cause = unwrap(e);
            if (cause instanceof RuntimeException runtimeException)
                throw runtimeException;
            if (cause instanceof Error error)
                throw error;
            throw new RuntimeException(cause);
        }
    }

    /**
     * Returns a caller-owned future without propagating cancellation or completion to the shared acquisition.
     *
     * @return the caller's token future
     */
    public CompletableFuture<T> tokenAsync() {
        var current = state;
        if (current.waiters() == null && !expired.test(current.token()))
            return completedFuture(current.token());

        CompletableFuture<T> waiting;
        boolean start;
        synchronized (lock) {
            current = state;
            var waiters = current.waiters();
            start = waiters == null;
            if (start) {
                if (!expired.test(current.token()))
                    return completedFuture(current.token());
                waiters = new HashSet<>();
                current = new State<>(current.token(), waiters);
                state = current;
            }
            waiting = register(waiters);
        }

        if (start)
            acquire(current);
        return waiting;
    }

    /**
     * Discards a matching cached token while leaving any active acquisition and its waiters in place.
     *
     * @param matches identifies the cached token to discard
     */
    public void invalidate(Predicate<T> matches) {
        requireNonNull(matches);
        synchronized (lock) {
            var current = state;
            if (nonNull(current.token()) && matches.test(current.token()))
                state = new State<>(null, current.waiters());
        }
    }

    private CompletableFuture<T> register(Set<CompletableFuture<T>> waiters) {
        var waiting = new CompletableFuture<T>();
        waiters.add(waiting);
        waiting.whenComplete((token, error) -> {
            synchronized (lock) {
                waiters.remove(waiting);
            }
        });
        return waiting;
    }

    private void acquire(State<T> current) {
        var result = new CompletableFuture<T>();
        result.orTimeout(timeoutNanos, TimeUnit.NANOSECONDS)
            .whenComplete((token, error) -> complete(current, token, error));

        try {
            var source = requireNonNull(acquire.get(), "Token acquisition future must not be null");
            result.exceptionally(error -> {
                if (error instanceof TimeoutException)
                    CompletableFuture.runAsync(() -> source.cancel(true));
                return null;
            });
            source.whenComplete((token, error) -> {
                if (error == null)
                    result.complete(token);
                else
                    result.completeExceptionally(new CompletionException(error));
            });
        } catch (Throwable error) {
            result.completeExceptionally(new CompletionException(error));
        }
    }

    private void complete(State<T> current, T token, Throwable error) {
        boolean timeout = error instanceof TimeoutException;
        var failure = timeout ? new HttpTimeoutException("Token acquisition exceeded its timeout") : unwrap(error);
        if (failure == null && token == null)
            failure = new NullPointerException("Token response must not be null");

        List<CompletableFuture<T>> waiters;
        synchronized (lock) {
            state = new State<>(failure == null ? token : state.token(), null);
            waiters = new ArrayList<>(current.waiters());
            current.waiters().clear();
        }

        if (waiters.isEmpty())
            return;
        var completionFailure = failure == null ? null : new CompletionException(failure);
        if (waiters.size() == 1 && !timeout) {
            completeWaiter(waiters.get(0), token, completionFailure);
            return;
        }

        // Service callbacks may be waiting for a token on a single-threaded callback executor.
        for (var waiter : waiters)
            CompletableFuture.runAsync(() -> completeWaiter(waiter, token, completionFailure));
    }

    private void completeWaiter(CompletableFuture<T> waiter, T token, CompletionException failure) {
        if (failure == null)
            waiter.complete(token);
        else
            waiter.completeExceptionally(failure);
    }

    private static Throwable unwrap(Throwable error) {
        while ((error instanceof CompletionException || error instanceof ExecutionException) && error.getCause() != null)
            error = error.getCause();
        return error;
    }

    private record State<T>(T token, Set<CompletableFuture<T>> waiters) {}
}
