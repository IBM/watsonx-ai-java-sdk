/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.gateway.chat;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static java.util.concurrent.CompletableFuture.completedFuture;
import static java.util.Objects.nonNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledInNativeImage;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.junit.jupiter.MockitoExtension;
import com.ibm.watsonx.ai.AbstractWatsonxTest;
import com.ibm.watsonx.ai.chat.ChatHandler;
import com.ibm.watsonx.ai.chat.ChatResponse;
import com.ibm.watsonx.ai.chat.model.ChatMessage;
import com.ibm.watsonx.ai.chat.model.CompletedToolCall;
import com.ibm.watsonx.ai.chat.model.FinishReason;
import com.ibm.watsonx.ai.chat.model.PartialChatResponse;
import com.ibm.watsonx.ai.chat.model.UserMessage;
import com.sun.net.httpserver.HttpServer;

@ExtendWith(MockitoExtension.class)
@Isolated("Asserts the absence of callbacks within timing windows; must run without concurrent CPU contention.")
@DisabledInNativeImage
public class ModelGatewayChatStreamingCancellationTest extends AbstractWatsonxTest {

    /**
     * Counts every callback and cancels the future once a given number of partial responses has been delivered.
     */
    static final class Recorder implements ChatHandler {

        final CompletableFuture<CompletableFuture<ChatResponse>> future = new CompletableFuture<>();
        final AtomicInteger partialResponses = new AtomicInteger();
        final AtomicInteger completeResponses = new AtomicInteger();
        final AtomicInteger errors = new AtomicInteger();
        final CountDownLatch cancelled = new CountDownLatch(1);

        private final int cancelAfterPartialResponses;

        Recorder(int cancelAfterPartialResponses) {
            this.cancelAfterPartialResponses = cancelAfterPartialResponses;
        }

        @Override
        public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {
            if (partialResponses.incrementAndGet() == cancelAfterPartialResponses) {
                future.join().cancel(true);
                cancelled.countDown();
            }
        }

        @Override
        public void onCompleteResponse(ChatResponse completeResponse) {
            completeResponses.incrementAndGet();
        }

        @Override
        public void onError(Throwable error) {
            errors.incrementAndGet();
        }
    }

    static String body(int deltas) {
        var body = new StringBuilder();

        for (int i = 1; i <= deltas; i++)
            body.append(
                """
                    data: {"id":"chatcmpl-1","object":"chat.completion.chunk","choices":[{"index":0,"delta":{"content":"chunk%d"},"finish_reason":"","logprobs":null}],"created":1749736055,"model":"gpt-4o","usage":null,"cached":false}

                    """
                    .formatted(i));

        body.append(
            """
                data: {"id":"chatcmpl-1","object":"chat.completion.chunk","choices":[{"index":0,"delta":{"content":""},"finish_reason":"stop","logprobs":null}],"created":1749736055,"model":"gpt-4o","usage":{"prompt_tokens":38,"completion_tokens":3,"total_tokens":41},"cached":false}

                data: [DONE]
                """);

        return body.toString();
    }

    ModelGatewayChatService service() {
        return ModelGatewayChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("gpt-4o")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .version(API_VERSION)
            .build();
    }

    CompletableFuture<ChatResponse> start(Recorder recorder) {
        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-token"));
        var future = service().chatStreaming(List.<ChatMessage>of(UserMessage.text("Tell me a long story")), recorder);
        recorder.future.complete(future);
        return future;
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void should_complete_at_the_end_marker_before_the_http_body_closes(boolean logResponses) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var closeBody = new CountDownLatch(1);
        var bodyClosed = new CountDownLatch(1);
        server.createContext("/ml/gateway/v1/chat/completions", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, 0);
                var body = exchange.getResponseBody();
                body.write(
                    """
                        data: {"choices":[{"index":0,"delta":{"role":"assistant","content":"Ready"}}]}

                        data: {"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"id":"call-1","type":"function","function":{"name":"time","arguments":"{}"}}]}}]}

                        data: [DONE]
                        """
                        .getBytes(StandardCharsets.UTF_8));
                if (!logResponses) {
                    body.write(
                        """

                            data: {"choices":[{"index":0,"delta":{"content":"unexpected"}}]}

                            event: error
                            data: unexpected error

                            """
                            .getBytes(StandardCharsets.UTF_8));
                }
                body.flush();
                closeBody.await();
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            } finally {
                bodyClosed.countDown();
            }
        });
        server.start();

        var releaseMarkerLog = new CompletableFuture<Void>();
        try {
            when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-token"));
            var loggedEvents = new CopyOnWriteArrayList<String>();
            var loggedBeforeCompletion = new AtomicReference<List<String>>();
            var markerLogStarted = new CountDownLatch(1);
            var builder = ModelGatewayChatService.builder()
                .authenticator(mockAuthenticator)
                .modelId("gpt-4o")
                .baseUrl("http://127.0.0.1:%d".formatted(server.getAddress().getPort()));
            if (logResponses) {
                builder.logResponses(entry -> {
                    var data = entry.body();
                    if ("data: [DONE]".equals(data)) {
                        markerLogStarted.countDown();
                        releaseMarkerLog.join();
                    }
                    if (nonNull(data) && data.startsWith("data: "))
                        loggedEvents.add(data);
                });
            }
            var callbacks = new CopyOnWriteArrayList<String>();
            var future = builder.build().chatStreaming("What time is it?", new ChatHandler() {
                @Override
                public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {
                    callbacks.add(partialResponse);
                }

                @Override
                public void onCompleteToolCall(CompletedToolCall toolCall) {
                    callbacks.add(toolCall.toolCall().function().name());
                }

                @Override
                public void onCompleteResponse(ChatResponse completeResponse) {
                    loggedBeforeCompletion.set(List.copyOf(loggedEvents));
                    callbacks.add("complete");
                }

                @Override
                public void onError(Throwable error) {
                    callbacks.add("error");
                }
            });

            if (logResponses) {
                assertTrue(markerLogStarted.await(5, TimeUnit.SECONDS));
                assertFalse(future.isDone());
                releaseMarkerLog.complete(null);
            }

            var response = future.get(5, TimeUnit.SECONDS);

            assertEquals(1, bodyClosed.getCount());
            assertFalse(future.isCancelled());
            assertEquals("Ready", response.toAssistantMessage().content());
            assertEquals(FinishReason.TOOL_CALLS, response.finishReason());
            assertEquals(List.of("Ready", "time", "complete"), callbacks);
            if (logResponses) {
                var events = loggedBeforeCompletion.get();
                assertEquals(3, events.size());
                assertEquals("data: [DONE]", events.get(2));
            }
        } finally {
            releaseMarkerLog.complete(null);
            closeBody.countDown();
            server.stop(0);
        }
    }

    @Test
    void should_cancel_transport_before_response_headers() {
        var recorder = new Recorder(0);

        assertCancelsTransport(() -> start(recorder));

        assertEquals(0, recorder.partialResponses.get());
        assertEquals(0, recorder.completeResponses.get());
        assertEquals(0, recorder.errors.get());
        verify(mockSecureHttpClient, times(1)).sendAsync(any(), any());
    }

    @Test
    void should_not_send_retry_after_cancellation() {
        var recorder = new Recorder(0);

        assertCancelsRetry(() -> start(recorder));

        assertEquals(0, recorder.partialResponses.get());
        assertEquals(0, recorder.completeResponses.get());
        assertEquals(0, recorder.errors.get());
    }

    @Test
    void should_stop_delivering_callbacks_after_cancel() throws Exception {

        wireMock.stubFor(post("/ml/gateway/v1/chat/completions?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "text/event-stream")
                .withChunkedDribbleDelay(40, 4000)
                .withBody(body(12))));

        var recorder = new Recorder(2);
        var future = start(recorder);

        assertTrue(recorder.cancelled.await(10, TimeUnit.SECONDS), "the second partial response was never delivered");

        // Well inside the remaining dribble window: further chunks would still be arriving if the stream had not been stopped.
        Thread.sleep(1000);

        assertEquals(2, recorder.partialResponses.get());
        assertEquals(0, recorder.completeResponses.get());
        assertEquals(0, recorder.errors.get());
        assertTrue(future.isCancelled());
        assertThrows(CancellationException.class, future::join);
    }

    @Test
    void should_deliver_no_callback_when_cancelled_before_the_first_chunk() throws Exception {

        wireMock.stubFor(post("/ml/gateway/v1/chat/completions?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "text/event-stream")
                .withFixedDelay(800)
                .withBody(body(12))));

        var recorder = new Recorder(0);
        var future = start(recorder);

        future.cancel(true);
        Thread.sleep(2000);

        assertEquals(0, recorder.partialResponses.get());
        assertEquals(0, recorder.completeResponses.get());
        assertEquals(0, recorder.errors.get());
        assertTrue(future.isCancelled());
    }
}
