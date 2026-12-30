/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.textprocessing.storage.internal;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import java.time.Duration;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

class LoadingCacheTest {

    @Test
    void should_share_one_lookup_and_allow_loading_a_colliding_key() throws Exception {
        var cache = new LoadingCache<String, String>();
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(3);
        try {
            var first = executor.submit(() -> cache.get("Aa", key -> {
                started.countDown();
                await(release);
                return "first";
            }));
            await(started);

            var sameKey = executor.submit(() -> cache.get("Aa", key -> fail("The lookup is already in progress")));
            var otherKey = executor.submit(() -> cache.get("BB", key -> "other"));
            // Aa and BB have the same hash code, so holding a map bin lock would block this lookup.
            assertEquals("other", otherKey.get(5, SECONDS));

            release.countDown();
            assertEquals("first", first.get(5, SECONDS));
            assertEquals("first", sameKey.get(5, SECONDS));
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void should_keep_waiter_interrupted_while_returning_result() throws Exception {
        var cache = new LoadingCache<String, String>();
        var started = new CountDownLatch(1);
        var waiterStarted = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> cache.get("key", key -> {
                started.countDown();
                await(release);
                return "value";
            }));
            await(started);

            var waiting = executor.submit(() -> {
                Thread.currentThread().interrupt();
                waiterStarted.countDown();
                assertEquals("value", cache.get("key", key -> fail("The lookup is already in progress")));
                return Thread.currentThread().isInterrupted();
            });
            await(waiterStarted);

            release.countDown();
            assertEquals("value", first.get(5, SECONDS));
            assertTrue(waiting.get(5, SECONDS));
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void should_retry_a_failed_lookup() {
        var cache = new LoadingCache<String, String>();
        var failure = new CompletionException(new IllegalStateException("The storage request failed"));

        assertSame(failure, assertThrows(CompletionException.class, () -> cache.get("key", key -> {
            throw failure;
        })));
        assertEquals("retried", cache.get("key", key -> "retried"));
        assertEquals("retried", cache.get("key", key -> fail("The successful entry is cached")));
    }

    @Test
    void should_report_a_recursive_lookup_and_allow_retry() {
        var cache = new LoadingCache<String, String>();

        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> assertThrows(IllegalStateException.class,
            () -> cache.get("key", key -> cache.get(key, ignored -> fail("The lookup is already in progress")))));
        assertEquals("retried", cache.get("key", key -> "retried"));
    }

    private static void await(CountDownLatch latch) {
        assertTrue(assertDoesNotThrow(() -> latch.await(5, SECONDS)));
    }
}
