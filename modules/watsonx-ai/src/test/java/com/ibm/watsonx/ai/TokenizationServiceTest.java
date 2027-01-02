/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpResponse.BodyHandler;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledInNativeImage;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.Isolated;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.skyscreamer.jsonassert.JSONAssert;
import com.ibm.watsonx.ai.core.Json;
import com.ibm.watsonx.ai.core.provider.ExecutorProvider;
import com.ibm.watsonx.ai.tokenization.TokenizationParameters;
import com.ibm.watsonx.ai.tokenization.TokenizationService;
import com.ibm.watsonx.ai.utils.HttpUtils;

@SuppressWarnings("unchecked")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@Isolated("Verifies executor/thread behavior with tight timeouts; must run without concurrent CPU contention.")
@DisabledInNativeImage
public class TokenizationServiceTest extends AbstractWatsonxTest {

    @BeforeEach
    void setUp() {
        when(mockAuthenticator.token()).thenReturn("my-super-token");
        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));
    }

    @Test
    void should_cancel_tokenization_transport_before_response_headers() {
        assertCancelsTransport(() -> TokenizationService.builder()
            .baseUrl("https://test.com")
            .authenticator(mockAuthenticator)
            .projectId("project-id")
            .modelId("model-id")
            .build()
            .tokenizeAsync("Hello"));
    }

    @Test
    void should_not_send_tokenization_retry_after_cancellation() {
        assertCancelsRetry(() -> TokenizationService.builder()
            .baseUrl("https://test.com")
            .authenticator(mockAuthenticator)
            .projectId("project-id")
            .modelId("model-id")
            .build()
            .tokenizeAsync("Hello"));
    }

    @Test
    void should_tokenize_text_synchronously() throws Exception {

        final String REQUEST = """
            {
              "model_id": "google/flan-ul2",
              "input": "Write a tagline for an alumni association: Together we",
              "project_id": "12ac4cf1-252f-424b-b52d-5cdd9814987f",
              "parameters": {"return_tokens": false}
            }""";

        final String RESPONSE = """
            {
              "model_id": "google/flan-ul2",
              "result": {
                "token_count": 11
              }
            }""";

        when(mockHttpResponse.statusCode()).thenReturn(200);
        when(mockHttpResponse.body()).thenReturn(RESPONSE);
        when(mockSecureHttpClient.send(mockHttpRequest.capture(), any(BodyHandler.class))).thenReturn(mockHttpResponse);

        withWatsonxServiceMock(() -> {
            var tokenizationService = TokenizationService.builder()
                .baseUrl(CloudRegion.LONDON)
                .authenticator(mockAuthenticator)
                .projectId("12ac4cf1-252f-424b-b52d-5cdd9814987f")
                .modelId("google/flan-ul2")
                .build();

            var response = tokenizationService.tokenize("Write a tagline for an alumni association: Together we");

            JSONAssert.assertEquals(REQUEST, HttpUtils.bodyPublisherToString(mockHttpRequest), true);
            JSONAssert.assertEquals(RESPONSE, Json.toJson(response), true);
        });
    }

    @Test
    void should_tokenize_text_asynchronously() throws Exception {

        final String REQUEST = """
            {
              "model_id": "google/flan-ul2",
              "input": "Write a tagline for an alumni association: Together we",
              "project_id": "12ac4cf1-252f-424b-b52d-5cdd9814987f",
              "parameters": {"return_tokens": false}
            }""";

        final String RESPONSE = """
            {
              "model_id": "google/flan-ul2",
              "result": {
                "token_count": 11
              }
            }""";

        when(mockHttpResponse.statusCode()).thenReturn(200);
        when(mockHttpResponse.body()).thenReturn(RESPONSE);
        when(mockSecureHttpClient.sendAsync(mockHttpRequest.capture(), any(BodyHandler.class))).thenReturn(completedFuture(mockHttpResponse));

        withWatsonxServiceMock(() -> {
            var tokenizationService = TokenizationService.builder()
                .baseUrl(CloudRegion.LONDON)
                .authenticator(mockAuthenticator)
                .projectId("12ac4cf1-252f-424b-b52d-5cdd9814987f")
                .modelId("google/flan-ul2")
                .build();

            try {
                var response = tokenizationService.tokenizeAsync("Write a tagline for an alumni association: Together we").get();
                JSONAssert.assertEquals(REQUEST, HttpUtils.bodyPublisherToString(mockHttpRequest), true);
                JSONAssert.assertEquals(RESPONSE, Json.toJson(response), true);
            } catch (Exception e) {
                fail(e);
            }
        });
    }

    @Test
    void should_tokenize_text_with_parameter() throws Exception {

        final String REQUEST = """
            {
              "model_id": "google/flan-ul2",
              "input": "Write a tagline for an alumni association: Together we",
              "parameters": {
                "return_tokens": true
              },
              "project_id": "12ac4cf1-252f-424b-b52d-5cdd9814987f"
            }""";

        final String RESPONSE = """
            {
              "model_id": "google/flan-ul2",
              "result": {
                "token_count": 11,
                "tokens": [
                  "Write",
                  "a",
                  "tag",
                  "line",
                  "for",
                  "an",
                  "alumni",
                  "associ",
                  "ation:",
                  "Together",
                  "we"
                ]
              }
            }""";

        when(mockHttpResponse.statusCode()).thenReturn(200);
        when(mockHttpResponse.body()).thenReturn(RESPONSE);
        when(mockSecureHttpClient.send(mockHttpRequest.capture(), any(BodyHandler.class))).thenReturn(mockHttpResponse);

        withWatsonxServiceMock(() -> {
            var tokenizationService = TokenizationService.builder()
                .baseUrl(CloudRegion.LONDON)
                .authenticator(mockAuthenticator)
                .projectId("12ac4cf1-252f-424b-b52d-5cdd9814987f")
                .modelId("google/flan-ul2")
                .build();

            var parameters = TokenizationParameters.builder()
                .returnTokens(true)
                .transactionId("my-transaction-id")
                .build();

            assertEquals(true, parameters.returnTokens());

            var response = tokenizationService.tokenize(
                "Write a tagline for an alumni association: Together we",
                parameters
            );

            JSONAssert.assertEquals(REQUEST, HttpUtils.bodyPublisherToString(mockHttpRequest), true);
            JSONAssert.assertEquals(RESPONSE, Json.toJson(response), true);
            assertEquals(mockHttpRequest.getValue().headers().firstValue(TRANSACTION_ID_HEADER).orElse(null), "my-transaction-id");
        });
    }

    @Test
    void should_override_default_parameters() throws Exception {

        final String REQUEST = """
            {
              "model_id": "my-model-id",
              "input": "Write a tagline for an alumni association: Together we",
              "project_id": "project-id",
              "space_id": "my-space-id",
              "parameters": {"return_tokens": false}
            }""";

        final String RESPONSE = """
            {
              "model_id": "my-model-id",
              "result": {
                "token_count": 11
              }
            }""";

        when(mockHttpResponse.statusCode()).thenReturn(200);
        when(mockHttpResponse.body()).thenReturn(RESPONSE);
        when(mockSecureHttpClient.send(mockHttpRequest.capture(), any(BodyHandler.class))).thenReturn(mockHttpResponse);

        withWatsonxServiceMock(() -> {
            var tokenizationService = TokenizationService.builder()
                .baseUrl(CloudRegion.LONDON)
                .authenticator(mockAuthenticator)
                .projectId("12ac4cf1-252f-424b-b52d-5cdd9814987f")
                .modelId("google/flan-ul2")
                .build();

            var parameters = TokenizationParameters.builder()
                .modelId("my-model-id")
                .projectId("project-id")
                .spaceId("my-space-id")
                .build();

            var response = tokenizationService.tokenize(
                "Write a tagline for an alumni association: Together we",
                parameters
            );

            JSONAssert.assertEquals(REQUEST, HttpUtils.bodyPublisherToString(mockHttpRequest), true);
            JSONAssert.assertEquals(RESPONSE, Json.toJson(response), true);
        });
    }

    @Test
    void should_throw_runtime_exception_when_tokenization_fails() throws Exception {

        when(mockSecureHttpClient.send(any(), any())).thenThrow(new IOException("error"));

        var tokenizationService = TokenizationService.builder()
            .baseUrl(CloudRegion.LONDON)
            .authenticator(mockAuthenticator)
            .projectId("12ac4cf1-252f-424b-b52d-5cdd9814987f")
            .modelId("google/flan-ul2")
            .build();

        assertThrows(RuntimeException.class, () -> tokenizationService.tokenize("test"));
    }

    @Test
    void should_send_tokenize_crypted_request() throws Exception {

        final String REQUEST = """
            {
              "model_id": "google/flan-ul2",
              "input": "Write a tagline for an alumni association: Together we",
              "project_id": "12ac4cf1-252f-424b-b52d-5cdd9814987f",
              "parameters": {"return_tokens": false},
              "crypto": {
                "key_ref": "key-ref",
              }
            }""";

        final String RESPONSE = """
            {
              "model_id": "google/flan-ul2",
              "result": {
                "token_count": 11
              }
            }""";

        when(mockHttpResponse.statusCode()).thenReturn(200);
        when(mockHttpResponse.body()).thenReturn(RESPONSE);
        when(mockSecureHttpClient.send(mockHttpRequest.capture(), any(BodyHandler.class))).thenReturn(mockHttpResponse);

        withWatsonxServiceMock(() -> {
            var tokenizationService = TokenizationService.builder()
                .baseUrl(CloudRegion.LONDON)
                .authenticator(mockAuthenticator)
                .projectId("12ac4cf1-252f-424b-b52d-5cdd9814987f")
                .modelId("google/flan-ul2")
                .build();

            var parameters = TokenizationParameters.builder().crypto("key-ref").build();
            var response = tokenizationService.tokenize("Write a tagline for an alumni association: Together we", parameters);

            JSONAssert.assertEquals(REQUEST, HttpUtils.bodyPublisherToString(mockHttpRequest), true);
            JSONAssert.assertEquals(RESPONSE, Json.toJson(response), true);
        });
    }

    @Test
    void should_use_correct_executors() throws Exception {

        when(mockHttpResponse.statusCode()).thenReturn(200);
        when(mockHttpResponse.body()).thenReturn("""
            {
              "model_id": "google/flan-ul2",
              "result": {
                "token_count": 11
              }
            }""");

        Executor ioExecutor = Executors.newSingleThreadExecutor(r -> {
            var thread = new Thread(r, "io-thread");
            thread.setDaemon(true);
            return thread;
        });

        try (MockedStatic<ExecutorProvider> mockedStatic = mockStatic(ExecutorProvider.class)) {
            mockedStatic.when(ExecutorProvider::ioExecutor).thenReturn(ioExecutor);

            withWatsonxServiceMock(() -> {

                when(mockSecureHttpClient.sendAsync(any(), any(BodyHandler.class)))
                    .thenReturn(completedFuture(mockHttpResponse));

                var tokenizationService = TokenizationService.builder()
                    .baseUrl(CloudRegion.LONDON)
                    .authenticator(mockAuthenticator)
                    .projectId("project-id")
                    .modelId("model-id")
                    .logRequests(true)
                    .logResponses(true)
                    .build();

                try {
                    // The tokenization payload is small, so it is parsed on the IO executor: no cpuExecutor hop is expected.
                    tokenizationService.tokenizeAsync("input").get(3, TimeUnit.SECONDS);
                    mockedStatic.verify(ExecutorProvider::cpuExecutor, never());
                } catch (Exception e) {
                    fail(e);
                }
            });
        }
    }

    @Test
    void should_preserve_tokenization_interruption() throws Exception {
        var interruption = new InterruptedException("Request interrupted");
        when(mockAuthenticator.token()).thenReturn("token");
        when(mockSecureHttpClient.send(any(), any())).thenThrow(interruption);

        withWatsonxServiceMock(() -> {
            var service = TokenizationService.builder().baseUrl(URI.create("http://localhost"))
                .authenticator(mockAuthenticator).projectId("project").modelId("model").build();
            assertPreservesInterrupt(interruption, () -> service.tokenize("input"));
        });
    }

    private void assertPreservesInterrupt(InterruptedException interruption, Runnable request) {
        try {
            var failure = assertThrows(RuntimeException.class, request::run);
            assertSame(interruption, failure.getCause());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }
}
