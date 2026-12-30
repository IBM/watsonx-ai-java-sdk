/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.core.internal;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.IOException;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CancellableFuturesTest {

    @Test
    void should_report_success_only_after_cancellation_is_visible() throws Exception {
        var response = new CancellableFutures.CancellableFuture<String>();
        var reentrantCancellation = new CompletableFuture<Boolean>();
        var releaseCleanup = new CountDownLatch(1);
        var workers = Executors.newFixedThreadPool(2, task -> {
            var thread = new Thread(task);
            thread.setDaemon(true);
            return thread;
        });
        response.onCancellation(() -> {
            reentrantCancellation.complete(response.cancel(false));
            try {
                releaseCleanup.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        try {
            var first = workers.submit(() -> response.cancel(true));
            assertFalse(reentrantCancellation.get(5, TimeUnit.SECONDS));
            var concurrent = workers.submit(() -> response.cancel(false));
            assertFalse(concurrent.get(5, TimeUnit.SECONDS));
            assertFalse(response.isDone());
            releaseCleanup.countDown();
            assertTrue(first.get(5, TimeUnit.SECONDS));
            assertTrue(response.isDone());
            assertTrue(response.isCancelled());
            assertTrue(response.cancel(false));
        } finally {
            releaseCleanup.countDown();
            workers.shutdownNow();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void should_cancel_the_owned_operation_before_invoking_a_caller_continuation(boolean compose) throws Exception {
        var pending = new CompletableFuture<String>();
        var response = compose ? CancellableFutures.thenCompose(completedFuture("first"), ignored -> pending)
            : CancellableFutures.thenApply(pending, value -> value);
        var enteredCallback = new CountDownLatch(1);
        var releaseCallback = new CountDownLatch(1);
        var worker = Executors.newSingleThreadExecutor();
        response.whenComplete((ignored, error) -> {
            enteredCallback.countDown();
            try {
                releaseCallback.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        try {
            var cancelling = worker.submit(() -> response.cancel(true));
            assertTrue(enteredCallback.await(5, TimeUnit.SECONDS));
            assertTrue(response.isCancelled());
            assertTrue(pending.isCancelled());
            releaseCallback.countDown();
            assertTrue(cancelling.get(5, TimeUnit.SECONDS));
        } finally {
            releaseCallback.countDown();
            worker.shutdownNow();
        }
    }

    @Test
    void should_compose_the_second_stage_with_the_first_result() throws Exception {
        var source = new CompletableFuture<String>();
        var composed = CancellableFutures.thenCompose(source, value -> completedFuture(value + "-second"));

        source.complete("first");

        assertEquals("first-second", composed.get(3, TimeUnit.SECONDS));
    }

    @Test
    void should_cancel_the_source_and_skip_the_second_stage_when_cancelled_while_the_first_stage_is_pending() {
        var source = new CompletableFuture<String>();
        var started = new AtomicInteger();
        var composed = CancellableFutures.thenCompose(source, value -> {
            started.incrementAndGet();
            return completedFuture(value);
        });

        assertTrue(composed.cancel(true));

        assertTrue(source.isCancelled());
        assertEquals(0, started.get());
    }

    @Test
    void should_cancel_the_active_second_stage_when_cancelled_after_the_first_stage_completed() {
        var source = new CompletableFuture<String>();
        var second = new CompletableFuture<String>();
        var composed = CancellableFutures.thenCompose(source, value -> second);

        source.complete("first");
        assertFalse(second.isDone());
        assertTrue(composed.cancel(true));

        assertTrue(second.isCancelled());
        assertThrows(CancellationException.class, () -> composed.get(3, TimeUnit.SECONDS));
    }

    @Test
    void should_cancel_a_second_stage_that_starts_after_the_composed_future_was_cancelled() throws Exception {
        var source = new CompletableFuture<String>();
        var second = new CompletableFuture<String>();
        var inMapper = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var composed = CancellableFutures.thenCompose(source, value -> {
            inMapper.countDown();
            try {
                assertTrue(release.await(10, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
            return second;
        });

        var completion = CompletableFuture.runAsync(() -> source.complete("first"));
        try {
            assertTrue(inMapper.await(10, TimeUnit.SECONDS));
            assertTrue(composed.cancel(true));
        } finally {
            release.countDown();
        }
        completion.get(10, TimeUnit.SECONDS);

        assertTrue(second.isCancelled());
        assertTrue(composed.isCancelled());
    }

    @Test
    void should_keep_the_second_stage_running_when_the_composed_future_is_left_alone() throws Exception {
        var source = new CompletableFuture<String>();
        var second = new CompletableFuture<String>();
        var composed = CancellableFutures.thenCompose(source, value -> second);

        source.complete("first");
        second.complete("done");

        assertFalse(second.isCancelled());
        assertEquals("done", composed.get(3, TimeUnit.SECONDS));
    }

    @Test
    void should_propagate_a_first_stage_failure_without_starting_the_second_stage() {
        var source = new CompletableFuture<String>();
        var started = new AtomicInteger();
        var failure = new IOException("failed");
        var composed = CancellableFutures.thenCompose(source, value -> {
            started.incrementAndGet();
            return completedFuture(value);
        });

        source.completeExceptionally(failure);

        assertSame(failure, assertThrows(ExecutionException.class, () -> composed.get(3, TimeUnit.SECONDS)).getCause());
        assertEquals(0, started.get());
    }

    @Test
    void should_propagate_a_second_stage_failure() {
        var failure = new IOException("failed");
        var composed = CancellableFutures.thenCompose(completedFuture("first"), value -> CompletableFuture.<String>failedFuture(failure));

        assertSame(failure, assertThrows(ExecutionException.class, () -> composed.get(3, TimeUnit.SECONDS)).getCause());
    }

    @Test
    void should_report_an_exception_thrown_by_the_mapper() {
        var failure = new IllegalStateException("mapper failed");
        var composed = CancellableFutures.<String, String>thenCompose(completedFuture("first"), value -> {
            throw failure;
        });

        var thrown = assertThrows(ExecutionException.class, () -> composed.get(3, TimeUnit.SECONDS));
        assertSame(failure, thrown.getCause());
        assertInstanceOf(IllegalStateException.class, thrown.getCause());
    }
}
