/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.core;

import static java.util.Objects.isNull;
import static java.util.concurrent.CompletableFuture.completedFuture;
import static java.util.concurrent.CompletableFuture.failedFuture;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledInNativeImage;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.ibm.watsonx.ai.core.internal.SharedTokenCache;
import com.ibm.watsonx.ai.core.provider.ExecutorProvider;

class SharedTokenCacheTest {

    @Test
    void should_keep_a_new_token_after_a_late_expiration_report_for_the_previous_token() throws Exception {
        var refresh = new CompletableFuture<String>();
        var calls = new AtomicInteger();
        var cache = new SharedTokenCache<String>(Objects::isNull,
            () -> calls.incrementAndGet() == 1 ? completedFuture("old") : refresh);
        assertEquals("old", cache.token());

        cache.invalidate("old"::equals);
        var waiting = cache.tokenAsync();
        cache.invalidate("old"::equals);
        assertFalse(waiting.isDone());
        refresh.complete("fresh");
        assertEquals("fresh", waiting.get(3, TimeUnit.SECONDS));

        cache.invalidate("old"::equals);
        assertEquals("fresh", cache.token());
        assertEquals(2, calls.get());
    }

    @Test
    void should_not_restore_an_invalidated_token_after_a_refresh_fails() {
        var expired = new AtomicBoolean();
        var calls = new AtomicInteger();
        var refresh = new CompletableFuture<String>();
        var cache = new SharedTokenCache<String>(token -> isNull(token) || expired.get(),
            () -> switch(calls.incrementAndGet()) {
                case 1 -> completedFuture("old");
                case 2 -> refresh;
                default -> completedFuture("fresh");
            });
        assertEquals("old", cache.token());

        expired.set(true);
        var waiting = cache.tokenAsync();
        cache.invalidate("old"::equals);
        refresh.completeExceptionally(new IOException("Token endpoint unavailable"));
        assertThrows(ExecutionException.class, () -> waiting.get(3, TimeUnit.SECONDS));

        expired.set(false);
        assertEquals("fresh", cache.token());
        assertEquals(3, calls.get());
    }

    @Test
    void should_expire_an_acquisition_and_ignore_a_late_response_when_the_source_cannot_be_cancelled() throws Exception {
        var cancelAttempted = new CountDownLatch(1);
        var stalled = new CompletableFuture<String>() {
            @Override
            public boolean cancel(boolean mayInterruptIfRunning) {
                cancelAttempted.countDown();
                return false;
            }
        };
        var calls = new AtomicInteger();
        var cache = new SharedTokenCache<String>(Objects::isNull,
            () -> calls.incrementAndGet() == 1 ? stalled : completedFuture("fresh"), Duration.ofMillis(400));

        var first = cache.tokenAsync();
        var second = cache.tokenAsync();
        assertInstanceOf(HttpTimeoutException.class, assertThrows(ExecutionException.class, () -> first.get(3, TimeUnit.SECONDS)).getCause());
        assertInstanceOf(HttpTimeoutException.class, assertThrows(ExecutionException.class, () -> second.get(3, TimeUnit.SECONDS)).getCause());
        assertTrue(cancelAttempted.await(3, TimeUnit.SECONDS));

        assertEquals("fresh", cache.token());
        assertTrue(stalled.complete("late"));
        assertEquals("fresh", cache.token());
        assertEquals(2, calls.get());
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void should_complete_other_waiters_even_when_inline_continuations_block(boolean timeout) throws Exception {
        var source = new CompletableFuture<String>();
        var duration = timeout ? Duration.ofMillis(400) : Duration.ofSeconds(60);
        var cache = new SharedTokenCache<String>(Objects::isNull, () -> source, duration);
        var entered = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        var first = cache.tokenAsync();
        var second = cache.tokenAsync();

        try {
            for (var waiter : List.of(first, second)) {
                waiter.whenComplete((token, error) -> {
                    entered.countDown();
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            if (!timeout)
                CompletableFuture.runAsync(() -> source.complete("token"));
            assertTrue(entered.await(3, TimeUnit.SECONDS));
        } finally {
            release.countDown();
        }
    }

    @Test
    @DisabledInNativeImage
    void should_complete_shared_waiters_when_a_service_callback_is_waiting_for_the_token() throws Exception {
        var callbackExecutor = ExecutorProvider.class.getDeclaredField("callbackExecutor");
        callbackExecutor.setAccessible(true);
        var previous = callbackExecutor.get(null);
        var callbacks = Executors.newSingleThreadExecutor();
        var source = new CompletableFuture<String>();
        var started = new CountDownLatch(1);
        var cache = new SharedTokenCache<String>(Objects::isNull, () -> {
            started.countDown();
            return source;
        });

        try {
            callbackExecutor.set(null, callbacks);
            var callback = callbacks.submit(cache::token);
            assertTrue(started.await(10, TimeUnit.SECONDS));
            var other = cache.tokenAsync();
            source.complete("token");

            assertEquals("token", callback.get(10, TimeUnit.SECONDS));
            assertEquals("token", other.get(10, TimeUnit.SECONDS));
        } finally {
            source.complete("token");
            callbacks.shutdownNow();
            callbackExecutor.set(null, previous);
        }
    }

    @Test
    @DisabledInNativeImage
    void should_remove_cancelled_waiters_while_the_shared_acquisition_is_still_running() throws Exception {
        var source = new CompletableFuture<String>();
        var cache = new SharedTokenCache<String>(Objects::isNull, () -> source);
        var surviving = cache.tokenAsync();

        for (int i = 0; i < 100; i++)
            assertTrue(cache.tokenAsync().cancel(false));

        var current = SharedTokenCache.class.getDeclaredField("state");
        current.setAccessible(true);
        var state = current.get(cache);
        var waiters = state.getClass().getDeclaredField("waiters");
        waiters.setAccessible(true);

        assertEquals(1, ((Collection<?>) waiters.get(state)).size());
        assertFalse(source.isDone());
        source.complete("token");
        assertEquals("token", surviving.get(3, TimeUnit.SECONDS));
    }

    @Test
    void should_isolate_caller_completion_and_cancellation_from_the_cache() throws Exception {
        var source = new CompletableFuture<String>();
        var calls = new AtomicInteger();
        var cache = new SharedTokenCache<String>(Objects::isNull, () -> {
            calls.incrementAndGet();
            return source;
        });

        var completedByCaller = cache.tokenAsync();
        var cancelledByCaller = cache.tokenAsync();
        var waiting = cache.tokenAsync();
        assertTrue(completedByCaller.complete("forged-token"));
        assertTrue(cancelledByCaller.cancel(true));
        assertFalse(source.isDone());

        source.complete("server-token");

        assertEquals("server-token", waiting.get(3, TimeUnit.SECONDS));
        assertEquals("server-token", cache.token());
        assertEquals("forged-token", completedByCaller.get(3, TimeUnit.SECONDS));
        assertEquals(1, calls.get());
    }

    @Test
    void should_release_all_waiters_after_a_synchronous_startup_rejection_and_allow_retry() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var calls = new AtomicInteger();
        var rejected = new RejectedExecutionException("Token executor rejected the acquisition");
        var cache = new SharedTokenCache<String>(Objects::isNull, () -> {
            if (calls.incrementAndGet() != 1)
                return completedFuture("recovered");
            started.countDown();
            try {
                assertTrue(release.await(10, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(e);
            }
            throw rejected;
        });
        var worker = Executors.newSingleThreadExecutor();

        try {
            var initiatingCall = worker.submit(cache::tokenAsync);
            assertTrue(started.await(10, TimeUnit.SECONDS));
            var waiting = new ArrayList<CompletableFuture<String>>();
            for (int i = 0; i < 20; i++)
                waiting.add(cache.tokenAsync());

            release.countDown();
            waiting.add(initiatingCall.get(10, TimeUnit.SECONDS));
            for (var waiter : waiting)
                assertSame(rejected, assertThrows(ExecutionException.class, () -> waiter.get(10, TimeUnit.SECONDS)).getCause());

            assertEquals("recovered", cache.token());
            assertEquals(2, calls.get());
        } finally {
            release.countDown();
            worker.shutdownNow();
        }
    }

    @Test
    void should_allow_retry_after_the_acquisition_source_is_cancelled() throws Exception {
        var source = new CompletableFuture<String>();
        var calls = new AtomicInteger();
        var cache = new SharedTokenCache<String>(Objects::isNull,
            () -> calls.incrementAndGet() == 1 ? source : completedFuture("recovered"));
        var first = cache.tokenAsync();
        var second = cache.tokenAsync();

        source.cancel(true);

        assertInstanceOf(CancellationException.class,
            assertThrows(ExecutionException.class, () -> first.get(3, TimeUnit.SECONDS)).getCause());
        assertInstanceOf(CancellationException.class,
            assertThrows(ExecutionException.class, () -> second.get(3, TimeUnit.SECONDS)).getCause());
        assertEquals("recovered", cache.token());
        assertEquals(2, calls.get());
    }

    @Test
    void should_preserve_checked_failures_for_synchronous_callers_and_allow_retry() {
        var failure = new IOException("Token transport failed");
        var calls = new AtomicInteger();
        var cache = new SharedTokenCache<String>(Objects::isNull,
            () -> calls.incrementAndGet() == 1 ? failedFuture(failure) : completedFuture("recovered"));

        assertSame(failure, assertThrows(RuntimeException.class, cache::token).getCause());
        assertEquals("recovered", cache.token());
    }

    @Test
    void should_preserve_runtime_failures_for_synchronous_callers() {
        var failure = new IllegalArgumentException("Invalid token credentials");
        var cache = new SharedTokenCache<String>(Objects::isNull, () -> failedFuture(failure));

        assertSame(failure, assertThrows(IllegalArgumentException.class, cache::token));
    }

    @Test
    void should_recover_after_a_provider_returns_a_null_future() throws Exception {
        var calls = new AtomicInteger();
        var cache = new SharedTokenCache<String>(Objects::isNull,
            () -> calls.incrementAndGet() == 1 ? null : completedFuture("recovered"));

        assertInstanceOf(NullPointerException.class,
            assertThrows(ExecutionException.class, () -> cache.tokenAsync().get(3, TimeUnit.SECONDS)).getCause());
        assertEquals("recovered", cache.token());
    }

    @Test
    void should_recover_after_a_provider_returns_a_null_response() throws Exception {
        var calls = new AtomicInteger();
        var cache = new SharedTokenCache<String>(Objects::isNull,
            () -> completedFuture(calls.incrementAndGet() == 1 ? null : "recovered"));

        assertInstanceOf(NullPointerException.class,
            assertThrows(ExecutionException.class, () -> cache.tokenAsync().get(3, TimeUnit.SECONDS)).getCause());
        assertEquals("recovered", cache.token());
    }

    @Test
    void should_keep_sharing_an_acquisition_that_never_completes_after_the_waiting_thread_is_interrupted() throws Exception {
        var never = new CompletableFuture<String>();
        var calls = new AtomicInteger();
        var started = new CountDownLatch(1);
        var cache = new SharedTokenCache<String>(Objects::isNull, () -> {
            calls.incrementAndGet();
            started.countDown();
            return never;
        });
        var failure = new AtomicReference<Throwable>();
        var interrupted = new AtomicReference<Boolean>();
        var waiting = new Thread(() -> {
            try {
                cache.token();
            } catch (Throwable e) {
                failure.set(e);
                interrupted.set(Thread.currentThread().isInterrupted());
            }
        });

        waiting.start();
        try {
            assertTrue(started.await(10, TimeUnit.SECONDS));
            waiting.interrupt();
            waiting.join(10_000);

            assertFalse(waiting.isAlive());
            assertInstanceOf(InterruptedException.class, failure.get().getCause());
            assertTrue(interrupted.get());
            assertFalse(never.isDone());

            var later = cache.tokenAsync();
            assertFalse(later.isDone());
            assertEquals(1, calls.get());

            never.complete("late-token");
            assertEquals("late-token", later.get(10, TimeUnit.SECONDS));
        } finally {
            never.complete("late-token");
            waiting.interrupt();
            waiting.join(10_000);
        }
    }

    @Test
    void should_allow_reentrant_refresh_without_clearing_a_newer_acquisition() throws Exception {
        var first = new CompletableFuture<String>();
        var second = new CompletableFuture<String>();
        var calls = new AtomicInteger();
        var cache = new SharedTokenCache<String>(token -> isNull(token) || "expired".equals(token),
            () -> calls.incrementAndGet() == 1 ? first : second);
        var next = new AtomicReference<CompletableFuture<String>>();
        var callback = cache.tokenAsync().thenRun(() -> next.set(cache.tokenAsync()));

        first.complete("expired");
        callback.get(3, TimeUnit.SECONDS);
        assertFalse(next.get().isDone());
        var concurrent = cache.tokenAsync();
        assertEquals(2, calls.get());

        second.complete("fresh");

        assertEquals("fresh", next.get().get(3, TimeUnit.SECONDS));
        assertEquals("fresh", concurrent.get(3, TimeUnit.SECONDS));
        assertEquals("fresh", cache.token());
        assertEquals(2, calls.get());
    }

    @Test
    void should_allow_reentrant_retry_from_a_failure_callback() throws Exception {
        var first = new CompletableFuture<String>();
        var second = new CompletableFuture<String>();
        var calls = new AtomicInteger();
        var cache = new SharedTokenCache<String>(Objects::isNull,
            () -> calls.incrementAndGet() == 1 ? first : second);
        var next = new AtomicReference<CompletableFuture<String>>();
        var waiting = cache.tokenAsync();
        var callback = waiting.whenComplete((token, error) -> next.set(cache.tokenAsync()));
        var failure = new IOException("First login failed");

        first.completeExceptionally(failure);

        assertSame(failure, assertThrows(ExecutionException.class, () -> callback.get(3, TimeUnit.SECONDS)).getCause());
        assertFalse(next.get().isDone());
        assertEquals(2, calls.get());
        second.complete("recovered");
        assertEquals("recovered", next.get().get(3, TimeUnit.SECONDS));
        assertEquals("recovered", cache.token());
    }
}
