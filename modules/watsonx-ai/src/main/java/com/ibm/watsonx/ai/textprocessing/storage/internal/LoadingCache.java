/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.textprocessing.storage.internal;

import static java.util.Objects.nonNull;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Shares each in-flight storage lookup while allowing the loader to perform I/O outside map locks.
 *
 * @param <K> the lookup key
 * @param <V> the cached value
 */
public final class LoadingCache<K, V> {

    private final ConcurrentHashMap<K, Lookup<V>> lookups = new ConcurrentHashMap<>();

    /**
     * Returns the cached value or loads it on the calling thread. Concurrent calls for the same key share the result. Only successful, non-null
     * values remain in the cache.
     *
     * @param key the lookup key
     * @param loader the function that loads a missing value
     * @return the cached or newly loaded value
     */
    public V get(K key, Function<? super K, ? extends V> loader) {
        var existing = lookups.get(key);
        if (nonNull(existing))
            return existing.await();

        var lookup = new Lookup<V>();
        existing = lookups.putIfAbsent(key, lookup);
        if (nonNull(existing))
            return existing.await();

        try {
            var value = loader.apply(key);
            if (value == null)
                lookups.remove(key, lookup);
            lookup.result.complete(value);
            return value;
        } catch (RuntimeException | Error failure) {
            lookups.remove(key, lookup);
            // Keep the original exception even when the loader threw a CompletionException.
            lookup.result.completeExceptionally(new CompletionException(failure));
            throw failure;
        } finally {
            lookup.loadingThread = null;
        }
    }

    private static final class Lookup<V> {
        private final CompletableFuture<V> result = new CompletableFuture<>();
        private volatile Thread loadingThread = Thread.currentThread();

        private V await() {
            if (loadingThread == Thread.currentThread() && !result.isDone())
                throw new IllegalStateException("Recursive cache lookup");
            try {
                return result.join();
            } catch (CompletionException e) {
                if (e.getCause() instanceof RuntimeException failure)
                    throw failure;
                if (e.getCause() instanceof Error failure)
                    throw failure;
                throw e;
            }
        }
    }
}
