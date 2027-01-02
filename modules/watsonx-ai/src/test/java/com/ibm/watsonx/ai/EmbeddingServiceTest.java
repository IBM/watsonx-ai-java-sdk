/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpHeaders;
import java.net.http.HttpResponse.BodyHandler;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledInNativeImage;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.skyscreamer.jsonassert.JSONAssert;
import com.ibm.watsonx.ai.core.Json;
import com.ibm.watsonx.ai.core.exception.JsonException;
import com.ibm.watsonx.ai.core.exception.model.WatsonxError;
import com.ibm.watsonx.ai.core.exception.model.WatsonxError.Error;
import com.ibm.watsonx.ai.embedding.EmbeddingParameters;
import com.ibm.watsonx.ai.embedding.EmbeddingResponse;
import com.ibm.watsonx.ai.embedding.EmbeddingResponse.Result;
import com.ibm.watsonx.ai.embedding.EmbeddingService;
import com.ibm.watsonx.ai.utils.HttpUtils;

@SuppressWarnings("unchecked")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisabledInNativeImage
public class EmbeddingServiceTest extends AbstractWatsonxTest {

    private final String MODEL_ID = "slate";
    private final String PROJECT_ID = "project_id";

    @BeforeEach
    void setUp() {
        when(mockAuthenticator.token()).thenReturn("my-super-token");
    }

    @Test
    void should_return_embeddings_for_multiple_inputs() throws Exception {

        final String REQUEST = """
            {
                "inputs": [
                    "Youth craves thrills while adulthood cherishes wisdom.",
                    "Youth seeks ambition while adulthood finds contentment.",
                    "Dreams chased in youth while goals pursued in adulthood."
                ],
                "model_id": "%s",
                "project_id": "%s"
            }""".formatted(MODEL_ID, PROJECT_ID);

        final String RESPONSE = """
            {
              "model_id": "%s",
              "results": [
                {
                  "embedding": [
                    -0.006929283,
                    -0.005336422,
                    -0.024047505
                  ]
                }
              ],
              "created_at": "2024-02-21T17:32:28Z",
              "input_token_count": 10
            }""".formatted(MODEL_ID);

        when(mockHttpResponse.statusCode()).thenReturn(200);
        when(mockHttpResponse.body()).thenReturn(RESPONSE);
        when(mockSecureHttpClient.send(mockHttpRequest.capture(), any(BodyHandler.class)))
            .thenReturn(mockHttpResponse);

        withWatsonxServiceMock(() -> {
            var embeddingService = EmbeddingService.builder()
                .authenticator(mockAuthenticator)
                .modelId(MODEL_ID)
                .logRequests(true)
                .projectId(PROJECT_ID)
                .baseUrl(CloudRegion.DALLAS)
                .build();

            var response = embeddingService.embed(
                "Youth craves thrills while adulthood cherishes wisdom.",
                "Youth seeks ambition while adulthood finds contentment.",
                "Dreams chased in youth while goals pursued in adulthood."
            );

            JSONAssert.assertEquals(REQUEST, HttpUtils.bodyPublisherToString(mockHttpRequest), true);
            JSONAssert.assertEquals(RESPONSE, Json.toJson(response), true);
        });
    }

    @Test
    void should_return_embeddings_with_parameters() throws Exception {

        final String REQUEST = """
            {
                "inputs": [
                    "Youth craves thrills while adulthood cherishes wisdom.",
                    "Youth seeks ambition while adulthood finds contentment.",
                    "Dreams chased in youth while goals pursued in adulthood."
                ],
                "model_id": "override-model",
                "project_id": "override-project-id",
                "space_id": "override-space-id",
                "parameters" : {
                    "truncate_input_tokens" : 512,
                    "return_options": {
                        "input_text": true
                    }
                }
            }""";

        final String RESPONSE = """
            {
              "model_id": "override-model",
              "results": [
                {
                  "embedding": [
                    -0.006929283,
                    -0.005336422,
                    -0.024047505
                  ],
                  "input": "Youth craves thrills while adulthood cherishes wisdom."
                },
                {
                  "embedding": [
                    -0.006929283,
                    -0.005336422,
                    -0.024047505
                  ],
                  "input": "Youth seeks ambition while adulthood finds contentment."
                },
                {
                  "embedding": [
                    -0.006929283,
                    -0.005336422,
                    -0.024047505
                  ],
                  "input": "Dreams chased in youth while goals pursued in adulthood."
                }
              ],
              "created_at": "2024-02-21T17:32:28Z",
              "input_token_count": 10
            }""";

        when(mockHttpResponse.statusCode()).thenReturn(200);
        when(mockHttpResponse.body()).thenReturn(RESPONSE);
        when(mockSecureHttpClient.send(mockHttpRequest.capture(), any(BodyHandler.class)))
            .thenReturn(mockHttpResponse);

        withWatsonxServiceMock(() -> {
            var embeddingService = EmbeddingService.builder()
                .authenticator(mockAuthenticator)
                .modelId(MODEL_ID)
                .logRequests(true)
                .projectId(PROJECT_ID)
                .baseUrl(CloudRegion.DALLAS)
                .build();

            var parameters = EmbeddingParameters.builder()
                .modelId("override-model")
                .projectId("override-project-id")
                .spaceId("override-space-id")
                .truncateInputTokens(512)
                .inputText(true)
                .transactionId("my-transaction-id")
                .build();

            assertEquals(512, parameters.truncateInputTokens());
            assertEquals(true, parameters.inputText());

            var inputs = List.of(
                "Youth craves thrills while adulthood cherishes wisdom.",
                "Youth seeks ambition while adulthood finds contentment.",
                "Dreams chased in youth while goals pursued in adulthood."
            );

            var response = embeddingService.embed(inputs, parameters);
            JSONAssert.assertEquals(REQUEST, HttpUtils.bodyPublisherToString(mockHttpRequest), true);
            JSONAssert.assertEquals(RESPONSE, Json.toJson(response), true);
            assertEquals(mockHttpRequest.getValue().headers().firstValue(TRANSACTION_ID_HEADER).orElse(null), "my-transaction-id");
        });
    }

    @Test
    void should_throw_runtime_exception_on_embedding_error() throws Exception {

        var error = new WatsonxError(
            400, "error", List.of(new Error("X", "X", "X")));

        var json = Json.toJson(error);

        when(mockHttpResponse.statusCode()).thenReturn(400);
        when(mockHttpResponse.body()).thenReturn(json);
        when(mockHttpResponse.headers()).thenReturn(HttpHeaders.of(Map.of("Content-Type", List.of("application/json")), (t, u) -> true));
        when(mockSecureHttpClient.send(mockHttpRequest.capture(), any(BodyHandler.class)))
            .thenReturn(mockHttpResponse);

        withWatsonxServiceMock(() -> {
            var embeddingService = EmbeddingService.builder()
                .authenticator(mockAuthenticator)
                .modelId(MODEL_ID)
                .logRequests(true)
                .projectId(PROJECT_ID)
                .baseUrl(CloudRegion.DALLAS)
                .build();

            var ex = assertThrows(RuntimeException.class, () -> embeddingService.embed("Hello"));
            JSONAssert.assertEquals(json, ex.getMessage(), true);
        });
    }

    @Test
    void should_throw_runtime_exception_on_http_client_error() throws Exception {

        when(mockSecureHttpClient.send(any(), any())).thenThrow(new IOException("IOException"));

        withWatsonxServiceMock(() -> {
            var embeddingService = EmbeddingService.builder()
                .baseUrl(CloudRegion.DALLAS)
                .authenticator(mockAuthenticator)
                .projectId("project-id")
                .modelId("model-id")
                .build();

            assertThrows(RuntimeException.class, () -> embeddingService.embed("test"), "IOException");
        });
    }

    @Test
    void should_send_embedded_crypted_request() throws Exception {

        final String REQUEST = """
            {
                "inputs": ["Youth craves thrills while adulthood cherishes wisdom."],
                "model_id": "slate",
                "project_id": "project_id",
                "crypto": {
                    "key_ref": "key-ref"
                }
            }""";

        final String RESPONSE = """
            {
              "model_id": "slate",
              "results": [
                {
                  "embedding": [
                    -0.006929283,
                    -0.005336422,
                    -0.024047505
                  ]
                }
              ],
              "created_at": "2024-02-21T17:32:28Z",
              "input_token_count": 10
            }""";

        when(mockHttpResponse.statusCode()).thenReturn(200);
        when(mockHttpResponse.body()).thenReturn(RESPONSE);
        when(mockSecureHttpClient.send(mockHttpRequest.capture(), any(BodyHandler.class)))
            .thenReturn(mockHttpResponse);

        withWatsonxServiceMock(() -> {
            var embeddingService = EmbeddingService.builder()
                .authenticator(mockAuthenticator)
                .modelId(MODEL_ID)
                .projectId(PROJECT_ID)
                .logRequests(true)
                .baseUrl(CloudRegion.DALLAS)
                .build();

            var inputs = List.of("Youth craves thrills while adulthood cherishes wisdom.");
            var parameters = EmbeddingParameters.builder().crypto("key-ref").build();

            embeddingService.embed(inputs, parameters);
            JSONAssert.assertEquals(REQUEST, HttpUtils.bodyPublisherToString(mockHttpRequest), true);
        });
    }

    @Test
    void should_handle_parallel_requests_for_large_input_batches() throws Exception {

        when(mockAuthenticator.token()).thenReturn("token");

        String BASE_URL = "http://localhost:%s".formatted(wireMock.getPort());
        String path = "/ml/v1/text/embeddings?version=%s".formatted(API_VERSION);

        wireMock.stubFor(post(path)
            .withRequestBody(containing("\"Input text 0\""))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(embeddingBatch(0, 1000, "2024-02-21T17:32:28Z"))));

        wireMock.stubFor(post(path)
            .withRequestBody(containing("\"Input text 1000\""))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(embeddingBatch(1000, 2000, "2024-02-21T17:32:29Z"))));

        wireMock.stubFor(post(path)
            .withRequestBody(containing("\"Input text 2000\""))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(embeddingBatch(2000, 2500, "2024-02-21T17:32:30Z"))));

        var embeddingService = EmbeddingService.builder()
            .authenticator(mockAuthenticator)
            .modelId(MODEL_ID)
            .projectId(PROJECT_ID)
            .baseUrl(BASE_URL)
            .concurrencyLimit(2)
            .build();

        List<String> inputs = new ArrayList<>();
        for (int i = 0; i < 2500; i++)
            inputs.add("Input text " + i);

        var response = embeddingService.embed(inputs);

        assertEquals(MODEL_ID, response.modelId());
        assertEquals(2500, response.results().size());
        assertEquals(2500, response.inputTokenCount());
        assertEquals("2024-02-21T17:32:28Z", response.createdAt());
        assertEquals(IntStream.range(0, 2500).mapToObj(i -> List.of((float) i)).toList(),
            response.results().stream().map(Result::embedding).toList());
    }

    private String embeddingBatch(int start, int end, String createdAt) {
        var results = IntStream.range(start, end).mapToObj(i -> new Result(List.of((float) i), null)).toList();
        return Json.toJson(new EmbeddingResponse(MODEL_ID, createdAt, results, end - start));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "{}|0",
            "{\"results\":[]}|0",
            "{\"results\":[{\"embedding\":[2.0]}]}|1",
            "{\"results\":[{\"embedding\":[2.0]},{\"embedding\":[3.0]},{\"embedding\":[4.0]}]}|3"
    })
    void should_reject_a_batch_with_the_wrong_number_of_embeddings(String payload, int received) {
        when(mockAuthenticator.token()).thenReturn("token");
        var path = urlPathEqualTo("/ml/v1/text/embeddings");
        wireMock.stubFor(post(path).withRequestBody(containing("\"a\""))
            .willReturn(aResponse().withStatus(200).withBody(embeddingBatch(0, 2, "first"))));
        wireMock.stubFor(post(path).withRequestBody(containing("\"c\""))
            .willReturn(aResponse().withStatus(200).withBody(payload)));

        var service = EmbeddingService.builder()
            .authenticator(mockAuthenticator)
            .modelId(MODEL_ID)
            .projectId(PROJECT_ID)
            .baseUrl(wireMock.getRuntimeInfo().getHttpBaseUrl())
            .batchSize(2)
            .concurrencyLimit(1)
            .build();

        var error = assertThrows(JsonException.class, () -> service.embed("a", "b", "c", "d", "e"));
        assertEquals("Expected 2 embeddings for the batch at input index 2, but received " + received, error.getMessage());
        wireMock.verify(2, postRequestedFor(path));
    }

    @ParameterizedTest
    @ValueSource(ints = { Integer.MIN_VALUE, -1, 0, 1001, Integer.MAX_VALUE })
    void should_reject_batch_size_outside_the_allowed_range(int batchSize) {
        var ex = assertThrows(IllegalArgumentException.class, () -> EmbeddingService.builder().batchSize(batchSize));
        assertEquals("batchSize must be between 1 and 1000", ex.getMessage());
    }

    @ParameterizedTest
    @ValueSource(ints = { Integer.MIN_VALUE, -1, 0, 11, Integer.MAX_VALUE })
    void should_reject_concurrency_limit_outside_the_allowed_range(int concurrencyLimit) {
        var ex = assertThrows(IllegalArgumentException.class, () -> EmbeddingService.builder().concurrencyLimit(concurrencyLimit));
        assertEquals("concurrencyLimit must be between 1 and 10", ex.getMessage());
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 500, 1000 })
    void should_accept_batch_size_within_the_allowed_range(int batchSize) {
        assertDoesNotThrow(() -> EmbeddingService.builder().batchSize(batchSize));
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 5, 10 })
    void should_accept_concurrency_limit_within_the_allowed_range(int concurrencyLimit) {
        assertDoesNotThrow(() -> EmbeddingService.builder().concurrencyLimit(concurrencyLimit));
    }

    @Test
    void should_split_inputs_using_the_configured_batch_size() throws Exception {
        when(mockAuthenticator.token()).thenReturn("token");

        String BASE_URL = "http://localhost:%s".formatted(wireMock.getPort());
        String path = "/ml/v1/text/embeddings";

        wireMock.stubFor(post(urlPathEqualTo(path))
            .withRequestBody(containing("\"a\""))
            .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json").withBody("""
                {"model_id": "%s", "results": [{"embedding": [1.0]}, {"embedding": [2.0]}], "created_at": "first", "input_token_count": 4}
                """.formatted(MODEL_ID))));
        wireMock.stubFor(post(urlPathEqualTo(path))
            .withRequestBody(containing("\"c\""))
            .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json").withBody("""
                {"model_id": "%s", "results": [{"embedding": [3.0]}, {"embedding": [4.0]}], "created_at": "second", "input_token_count": 6}
                """.formatted(MODEL_ID))));
        wireMock.stubFor(post(urlPathEqualTo(path))
            .withRequestBody(containing("\"e\""))
            .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json").withBody("""
                {"model_id": "%s", "results": [{"embedding": [5.0]}], "created_at": "third", "input_token_count": 2}
                """.formatted(MODEL_ID))));

        var embeddingService = EmbeddingService.builder()
            .authenticator(mockAuthenticator)
            .modelId(MODEL_ID)
            .projectId(PROJECT_ID)
            .baseUrl(BASE_URL)
            .batchSize(2)
            .build();

        var response = embeddingService.embed(List.of("a", "b", "c", "d", "e"));

        wireMock.verify(3, postRequestedFor(urlPathEqualTo(path)));
        assertEquals(5, response.results().size());
        assertEquals(List.of(1.0f, 2.0f, 3.0f, 4.0f, 5.0f), response.results().stream().map(r -> r.embedding().get(0)).toList());
        assertEquals(12, response.inputTokenCount());
        assertEquals("first", response.createdAt());
        assertEquals(MODEL_ID, response.modelId());
    }

    @Test
    void should_not_report_input_token_count_when_a_batch_omits_it() throws Exception {
        when(mockAuthenticator.token()).thenReturn("token");

        String BASE_URL = "http://localhost:%s".formatted(wireMock.getPort());
        String path = "/ml/v1/text/embeddings";

        wireMock.stubFor(post(urlPathEqualTo(path))
            .withRequestBody(containing("\"a\""))
            .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json").withBody("""
                {"model_id": "%s", "results": [{"embedding": [1.0]}], "created_at": "first", "input_token_count": 4}
                """.formatted(MODEL_ID))));
        wireMock.stubFor(post(urlPathEqualTo(path))
            .withRequestBody(containing("\"b\""))
            .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json").withBody("""
                {"model_id": "%s", "results": [{"embedding": [2.0]}], "created_at": "second"}
                """.formatted(MODEL_ID))));

        var embeddingService = EmbeddingService.builder()
            .authenticator(mockAuthenticator)
            .modelId(MODEL_ID)
            .projectId(PROJECT_ID)
            .baseUrl(BASE_URL)
            .batchSize(1)
            .build();

        var response = embeddingService.embed(List.of("a", "b"));

        assertEquals(2, response.results().size());
        assertNull(response.inputTokenCount());
    }

    @Test
    void should_send_batches_one_at_a_time_when_the_concurrency_limit_is_one() throws Exception {
        when(mockAuthenticator.token()).thenReturn("token");

        String BASE_URL = "http://localhost:%s".formatted(wireMock.getPort());
        String path = "/ml/v1/text/embeddings";
        int delayMillis = 200;

        wireMock.stubFor(post(urlPathEqualTo(path))
            .willReturn(aResponse().withStatus(200).withFixedDelay(delayMillis).withHeader("Content-Type", "application/json").withBody("""
                {"model_id": "%s", "results": [{"embedding": [1.0]}], "created_at": "now", "input_token_count": 1}
                """.formatted(MODEL_ID))));

        var embeddingService = EmbeddingService.builder()
            .authenticator(mockAuthenticator)
            .modelId(MODEL_ID)
            .projectId(PROJECT_ID)
            .baseUrl(BASE_URL)
            .batchSize(1)
            .concurrencyLimit(1)
            .build();

        long start = System.nanoTime();
        var response = embeddingService.embed(List.of("a", "b", "c"));
        long elapsedMillis = (System.nanoTime() - start) / 1_000_000;

        assertEquals(3, response.results().size());
        assertTrue(elapsedMillis >= 3L * delayMillis, () -> "Expected sequential batches, but the call took " + elapsedMillis + "ms");
    }

    @Test
    void should_preserve_embedding_interruption() throws Exception {
        var interruption = new InterruptedException("Request interrupted");
        when(mockAuthenticator.token()).thenReturn("token");
        when(mockSecureHttpClient.send(any(), any())).thenThrow(interruption);

        withWatsonxServiceMock(() -> {
            var service = EmbeddingService.builder().baseUrl(URI.create("http://localhost"))
                .authenticator(mockAuthenticator).projectId("project").modelId("model").build();
            assertPreservesInterrupt(interruption, () -> service.embed("input"));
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
