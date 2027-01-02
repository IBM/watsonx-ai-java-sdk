/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.core.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpResponse.BodySubscribers;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow.Subscriber;
import java.util.concurrent.Flow.Subscription;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import com.sun.net.httpserver.HttpServer;

@Timeout(15)
class HttpReadTimeoutTest {

    private static final int READ_TIMEOUT_MILLIS = 300;

    @ParameterizedTest(name = "async={0}, status={1}")
    @CsvSource({ "false, 200", "true, 200", "false, 503", "true, 503" })
    void should_time_out_an_idle_response_body(boolean async, int status) throws IOException {
        try (var server = new StallingServer(status)) {
            var transport = HttpClient.newHttpClient();
            HttpTimeoutException failure;
            if (async) {
                var client = AsyncHttpClient.builder().httpClient(transport).readTimeoutMillis(READ_TIMEOUT_MILLIS).build();
                var result = client.send(server.request(), BodyHandlers.ofString());
                var error = assertThrows(ExecutionException.class, () -> result.get(5, TimeUnit.SECONDS));
                failure = assertInstanceOf(HttpTimeoutException.class, error.getCause());
            } else {
                var client = SyncHttpClient.builder().httpClient(transport).readTimeoutMillis(READ_TIMEOUT_MILLIS).build();
                failure = assertThrows(HttpTimeoutException.class, () -> client.send(server.request(), BodyHandlers.ofString()));
            }
            assertTrue(failure.getMessage().contains("response body"));
        }
    }

    @Test
    void should_only_time_out_a_stream_while_more_data_is_requested() throws Exception {
        try (var server = new StallingServer(200)) {
            var transport = HttpClient.newHttpClient();
            var client = SyncHttpClient.builder().httpClient(transport).readTimeoutMillis(READ_TIMEOUT_MILLIS).build();
            try (var stream = client.send(server.request(), BodyHandlers.ofInputStream()).body()) {
                Thread.sleep(2L * READ_TIMEOUT_MILLIS);
                assertEquals('a', stream.read());
                var failure = assertThrows(IOException.class, stream::read);
                assertInstanceOf(HttpTimeoutException.class, failure.getCause());
            }
        }
    }

    @Test
    void should_deliver_initial_sse_data_and_fail_when_the_stream_stalls() throws Exception {
        try (var server = new StallingServer(200, "data: a\n\n")) {
            var received = new CompletableFuture<String>();
            var terminal = new CompletableFuture<Throwable>();
            var subscriber = new Subscriber<String>() {
                @Override
                public void onSubscribe(Subscription subscription) {
                    subscription.request(Long.MAX_VALUE);
                }

                @Override
                public void onNext(String line) {
                    received.complete(line);
                }

                @Override
                public void onError(Throwable error) {
                    terminal.complete(error);
                }

                @Override
                public void onComplete() {
                    terminal.complete(null);
                }
            };

            var client = AsyncHttpClient.builder().httpClient(HttpClient.newHttpClient()).readTimeoutMillis(READ_TIMEOUT_MILLIS).build();
            var response = client.send(server.request(), BodyHandlers.fromLineSubscriber(subscriber));
            assertEquals("data: a", received.get(5, TimeUnit.SECONDS));
            var error = assertThrows(ExecutionException.class, () -> response.get(5, TimeUnit.SECONDS));
            assertInstanceOf(HttpTimeoutException.class, error.getCause());
            assertInstanceOf(HttpTimeoutException.class, terminal.get(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void should_discard_a_queued_timeout_notification_after_cancellation() throws Exception {
        var tasks = new LinkedBlockingQueue<Runnable>();
        var handler = new ReadTimeoutBodyHandler<>(info -> BodySubscribers.ofString(StandardCharsets.UTF_8), 10, tasks::add);
        var body = handler.apply(null);
        var cancellations = new AtomicInteger();
        body.onSubscribe(new Subscription() {
            @Override
            public void request(long count) {}

            @Override
            public void cancel() {
                cancellations.incrementAndGet();
            }
        });

        var notifyTimeout = tasks.poll(5, TimeUnit.SECONDS);
        assertNotNull(notifyTimeout);
        handler.cancel();
        notifyTimeout.run();

        assertEquals(1, cancellations.get());
        assertFalse(body.getBody().toCompletableFuture().isDone());
    }

    private static final class StallingServer implements AutoCloseable {
        private final HttpServer server;
        private final CountDownLatch release = new CountDownLatch(1);

        private StallingServer(int status) throws IOException {
            this(status, "a");
        }

        private StallingServer(int status, String initialBody) throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                try (exchange) {
                    exchange.sendResponseHeaders(status, 0);
                    var output = exchange.getResponseBody();
                    output.write(initialBody.getBytes(StandardCharsets.UTF_8));
                    output.flush();
                    release.await();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            });
            server.start();
        }

        private HttpRequest request() {
            return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getAddress().getPort()))
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build();
        }

        @Override
        public void close() {
            release.countDown();
            server.stop(0);
        }
    }
}
