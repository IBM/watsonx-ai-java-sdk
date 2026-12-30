/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.core;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandler;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledInNativeImage;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.mockito.stubbing.Answer;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.ibm.watsonx.ai.core.auth.Authenticator;
import com.ibm.watsonx.ai.core.auth.cp4d.CP4DAuthenticator;
import com.ibm.watsonx.ai.core.auth.ibmcloud.IBMCloudAuthenticator;
import com.ibm.watsonx.ai.core.exception.AuthenticationTokenExpiredException;
import com.ibm.watsonx.ai.core.exception.AuthorizationRejectedException;
import com.ibm.watsonx.ai.core.exception.InvalidInputArgumentException;
import com.ibm.watsonx.ai.core.exception.InvalidRequestEntityException;
import com.ibm.watsonx.ai.core.exception.JsonTypeErrorException;
import com.ibm.watsonx.ai.core.exception.JsonValidationErrorException;
import com.ibm.watsonx.ai.core.exception.ModelNoSupportForFunctionException;
import com.ibm.watsonx.ai.core.exception.ModelNotSupportedException;
import com.ibm.watsonx.ai.core.exception.TokenQuotaReachedException;
import com.ibm.watsonx.ai.core.exception.UserAuthorizationFailedException;
import com.ibm.watsonx.ai.core.exception.WatsonxException;
import com.ibm.watsonx.ai.core.factory.HttpClientFactory;
import com.ibm.watsonx.ai.core.http.AsyncHttpClient;
import com.ibm.watsonx.ai.core.http.AsyncHttpInterceptor;
import com.ibm.watsonx.ai.core.http.interceptors.LoggerInterceptor;
import com.ibm.watsonx.ai.core.http.interceptors.LoggerInterceptor.LogMode;
import com.ibm.watsonx.ai.core.http.interceptors.RetryInterceptor;
import com.ibm.watsonx.ai.core.provider.ExecutorProvider;

@SuppressWarnings("unchecked")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisabledInNativeImage
public class AsyncHttpClientTest {

    @Mock
    HttpClient httpClient;

    @Mock
    HttpRequest httpRequest;

    @Mock
    BodyHandler<String> handler;

    @Mock
    HttpResponse<String> httpResponse;

    @Mock
    AsyncHttpInterceptor interceptor1;

    @Mock
    AsyncHttpInterceptor interceptor2;

    private final HttpRequest cancellationRequest = HttpRequest.newBuilder(URI.create("https://example.com"))
        .POST(HttpRequest.BodyPublishers.ofString("payload"))
        .build();

    @BeforeEach
    void setup() {
        when(httpRequest.uri()).thenReturn(URI.create("https://test.com"));
        when(httpRequest.method()).thenReturn("GET");
        when(httpRequest.headers()).thenReturn(HttpHeaders.of(Map.of(), (k, v) -> true));
    }

    @RegisterExtension
    WireMockExtension wireMock = WireMockExtension.newInstance()
        .options(wireMockConfig().dynamicPort().dynamicHttpsPort().http2PlainDisabled(true))
        .build();

    static final Answer<CompletableFuture<HttpResponse<String>>> CHAIN_MOCK = invocation -> {
        HttpRequest req = invocation.getArgument(0);
        BodyHandler<String> bh = invocation.getArgument(1);
        AsyncHttpInterceptor.AsyncChain chain = invocation.getArgument(3);
        return chain.proceed(req, bh);
    };

    @Test
    void should_send_http_request_with_interceptor() throws Exception {

        AsyncHttpClient client = AsyncHttpClient.builder()
            .httpClient(httpClient)
            .interceptor(interceptor1)
            .interceptor(interceptor2)
            .build();

        when(interceptor1.intercept(any(), eq(handler), anyInt(), any()))
            .thenAnswer(CHAIN_MOCK);

        when(interceptor2.intercept(any(), eq(handler), anyInt(), any()))
            .thenAnswer(CHAIN_MOCK);

        when(httpClient.sendAsync(any(), any(BodyHandler.class)))
            .thenReturn(completedFuture(httpResponse));

        var result = client.send(httpRequest, handler);

        assertEquals(httpResponse, result.get());

        InOrder inOrder = inOrder(interceptor1, interceptor2);
        inOrder.verify(interceptor1).intercept(any(), eq(handler), anyInt(), any());
        inOrder.verify(interceptor2).intercept(any(), eq(handler), anyInt(), any());
    }

    @Test
    void should_send_http_request_with_multiple_interceptors() throws Exception {

        AsyncHttpClient client = AsyncHttpClient.builder()
            .httpClient(httpClient)
            .interceptors(List.of(interceptor1, interceptor2))
            .build();

        when(interceptor1.intercept(any(), eq(handler), anyInt(), any()))
            .thenAnswer(CHAIN_MOCK);

        when(interceptor2.intercept(any(), eq(handler), anyInt(), any()))
            .thenAnswer(CHAIN_MOCK);

        when(httpClient.sendAsync(any(), any(BodyHandler.class)))
            .thenReturn(completedFuture(httpResponse));

        var result = client.send(httpRequest, handler);

        assertEquals(httpResponse, result.get());

        InOrder inOrder = inOrder(interceptor1, interceptor2);
        inOrder.verify(interceptor1).intercept(any(), eq(handler), anyInt(), any());
        inOrder.verify(interceptor2).intercept(any(), eq(handler), anyInt(), any());
    }

    @Test
    void should_send_http_request_without_interceptor() throws Exception {

        AsyncHttpClient client = AsyncHttpClient.builder()
            .httpClient(httpClient)
            .build();

        when(httpClient.sendAsync(any(), any(BodyHandler.class)))
            .thenReturn(completedFuture(httpResponse));

        var result = client.send(httpRequest, handler).get();
        assertEquals(httpResponse, result);
    }

    @Test
    void should_return_failed_future_when_interceptor_throws_synchronously() {

        AsyncHttpClient client = AsyncHttpClient.builder()
            .httpClient(httpClient)
            .interceptor(interceptor1)
            .build();

        var boom = new IllegalStateException("synchronous boom");
        when(interceptor1.intercept(any(), eq(handler), anyInt(), any())).thenThrow(boom);

        CompletableFuture<HttpResponse<String>> future = assertDoesNotThrow(() -> client.send(httpRequest, handler));
        assertTrue(future.isCompletedExceptionally());

        CompletionException ex = assertThrows(CompletionException.class, future::join);
        assertEquals(boom, ex.getCause());
    }

    @Test
    void should_retry_when_interceptor_throws_synchronously() throws Exception {

        RetryInterceptor retry = RetryInterceptor.builder()
            .maxRetries(1)
            .retryOn(IllegalStateException.class)
            .build();

        // Throws synchronously on the first invocation, then proceeds normally: this only retries if the
        // synchronous throw is turned into a failed future by the chain.
        AsyncHttpInterceptor flaky = new AsyncHttpInterceptor() {
            int calls = 0;

            @Override
            public <T> CompletableFuture<HttpResponse<T>> intercept(HttpRequest request, BodyHandler<T> bodyHandler, int index,
                AsyncHttpInterceptor.AsyncChain chain) {
                if (calls++ == 0)
                    throw new IllegalStateException("synchronous boom");
                return chain.proceed(request, bodyHandler);
            }
        };

        AsyncHttpClient client = AsyncHttpClient.builder()
            .httpClient(httpClient)
            .interceptor(retry)
            .interceptor(flaky)
            .build();

        when(httpClient.sendAsync(any(), any(BodyHandler.class)))
            .thenReturn(completedFuture(httpResponse));

        assertEquals(httpResponse, client.send(httpRequest, handler).get());
        verify(httpClient, times(1)).sendAsync(any(), any(BodyHandler.class));
    }

    @Test
    void should_not_be_affected_by_external_list_mutation_after_build() {

        List<AsyncHttpInterceptor> list = new ArrayList<>();
        list.add(interceptor1);

        AsyncHttpClient client = AsyncHttpClient.builder()
            .httpClient(httpClient)
            .interceptors(list)
            .build();

        list.clear();

        when(interceptor1.intercept(any(), eq(handler), anyInt(), any())).thenAnswer(CHAIN_MOCK);
        when(httpClient.sendAsync(any(), any(BodyHandler.class))).thenReturn(completedFuture(httpResponse));

        assertDoesNotThrow(() -> client.send(httpRequest, handler).get());
        verify(interceptor1).intercept(any(), eq(handler), anyInt(), any());
    }

    @Test
    void should_throw_exception_when_response_status_is_401() throws Exception {

        wireMock.stubFor(get(urlEqualTo("/test-401"))
            .willReturn(aResponse()
                .withStatus(401)
                .withHeader("Content-Type", "application/json")
                .withBody("""
                    {
                        "errors": [
                            {
                                "code": "authentication_token_not_valid",
                                "message": "Failed to authenticate the httpRequest due to invalid token",
                                "more_info": "https://cloud.ibm.com/apidocs/watsonx-ai#text-chat"
                            }
                        ],
                        "trace": "23e11747002c4d2919987401b745f6a7",
                        "status_code": 401
                    }""")));

        AsyncHttpClient client = AsyncHttpClient.builder().httpClient(HttpClient.newHttpClient()).build();

        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create("http://localhost:%s/test-401".formatted(wireMock.getPort())))
            .GET()
            .build();

        HttpResponse.BodyHandler<String> handler = HttpResponse.BodyHandlers.ofString();

        CompletionException ex = assertThrows(CompletionException.class, () -> client.send(request, handler).join());
        assertEquals(WatsonxException.class, ex.getCause().getClass());

        WatsonxException cause = (WatsonxException) ex.getCause();
        assertTrue(cause.getMessage().contains("authentication_token_not_valid"));
    }


    @Test
    void should_throw_exception_when_response_has_no_body() throws Exception {

        wireMock.stubFor(get(urlEqualTo("/test-401"))
            .willReturn(aResponse()
                .withStatus(401)
                .withHeader("Content-Type", "application/json")));

        AsyncHttpClient client = AsyncHttpClient.builder().httpClient(HttpClient.newHttpClient()).build();

        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create("http://localhost:%s/test-401".formatted(wireMock.getPort())))
            .GET()
            .build();

        CompletionException ex = assertThrows(CompletionException.class, () -> client.send(request, handler).join());
        assertEquals(WatsonxException.class, ex.getCause().getClass());
    }

    @Test
    void should_return_async_responses_in_order_of_completion_not_submission() throws Exception {

        var url = "http://localhost:%s/my-path".formatted(wireMock.getPort());

        wireMock.stubFor(post(urlEqualTo("/my-path"))
            .withHeader("response", equalTo("1"))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody("Response number 1")
                .withFixedDelay(1000))
        );

        wireMock.stubFor(post(urlEqualTo("/my-path"))
            .withHeader("response", equalTo("2"))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody("Response number 2")
                .withFixedDelay(500))
        );

        wireMock.stubFor(post(urlEqualTo("/my-path"))
            .withHeader("response", equalTo("3"))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody("Response number 3")
                .withFixedDelay(50))
        );

        var client = AsyncHttpClient.builder()
            .httpClient(HttpClient.newBuilder().executor(Executors.newSingleThreadExecutor()).build())
            .build();

        var response_1 = client.send(
            HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("response", "1")
                .POST(HttpRequest.BodyPublishers.noBody())
                .build(),
            BodyHandlers.ofString()
        );

        var response_2 = client.send(
            HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("response", "2")
                .POST(HttpRequest.BodyPublishers.noBody())
                .build(),
            BodyHandlers.ofString()
        );

        var response_3 = client.send(
            HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("response", "3")
                .POST(HttpRequest.BodyPublishers.noBody())
                .build(),
            BodyHandlers.ofString()
        );

        ConcurrentLinkedQueue<String> queue = new ConcurrentLinkedQueue<>();

        CompletableFuture.allOf(
            response_1.thenAccept(resp -> queue.add(resp.body())),
            response_2.thenAccept(resp -> queue.add(resp.body())),
            response_3.thenAccept(resp -> queue.add(resp.body()))
        ).join();

        assertEquals("Response number 3", queue.poll());
        assertEquals("Response number 2", queue.poll());
        assertEquals("Response number 1", queue.poll());
    }

    @Test
    void should_map_authentication_token_expired_exception() {

        wireMock.stubFor(get(urlEqualTo("/test-401"))
            .willReturn(aResponse()
                .withStatus(401)
                .withHeader("Content-Type", "application/json")
                .withBody("""
                    {
                        "errors": [
                            {
                                "code": "authentication_token_expired",
                                "message": "Failed to authenticate the request due to an expired token",
                                "more_info": "https://cloud.ibm.com/apidocs/watsonx-ai#text-chat"
                            }
                        ],
                        "trace": "d7b410d8847781df5c520b2269367bc7",
                        "status_code": 401
                    }""")));

        AsyncHttpClient client = AsyncHttpClient.builder().httpClient(HttpClient.newHttpClient()).build();

        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create("http://localhost:%s/test-401".formatted(wireMock.getPort())))
            .GET()
            .build();

        HttpResponse.BodyHandler<String> handler = HttpResponse.BodyHandlers.ofString();

        CompletionException ex = assertThrows(CompletionException.class, () -> client.send(request, handler).join());
        assertEquals(AuthenticationTokenExpiredException.class, ex.getCause().getClass());
        assertTrue(ex.getMessage().contains("authentication_token_expired"));
    }

    @Test
    void should_map_authorization_rejected_exception() {

        wireMock.stubFor(get(urlEqualTo("/test-403"))
            .willReturn(aResponse()
                .withStatus(403)
                .withHeader("Content-Type", "application/json")
                .withBody("""
                    {
                        "errors": [
                            {
                                "code": "authorization_rejected",
                                "message": "Authorization rejected",
                                "more_info": "https://cloud.ibm.com/apidocs/watsonx-ai#text-chat"
                            }
                        ],
                        "trace": "a1b2c3d4e5f6g7h8i9j0k1l2m3n4o5p6",
                        "status_code": 403
                    }""")));

        AsyncHttpClient client = AsyncHttpClient.builder().httpClient(HttpClient.newHttpClient()).build();

        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create("http://localhost:%s/test-403".formatted(wireMock.getPort())))
            .GET()
            .build();

        HttpResponse.BodyHandler<String> handler = HttpResponse.BodyHandlers.ofString();

        CompletionException ex = assertThrows(CompletionException.class, () -> client.send(request, handler).join());
        assertEquals(AuthorizationRejectedException.class, ex.getCause().getClass());
        assertTrue(ex.getMessage().contains("authorization_rejected"));
    }

    @Test
    void should_map_invalid_input_argument_exception() {

        wireMock.stubFor(get(urlEqualTo("/test-400"))
            .willReturn(aResponse()
                .withStatus(400)
                .withHeader("Content-Type", "application/json")
                .withBody("""
                    {
                        "errors": [
                            {
                                "code": "invalid_input_argument",
                                "message": "Invalid input argument provided",
                                "more_info": "https://cloud.ibm.com/apidocs/watsonx-ai#text-chat"
                            }
                        ],
                        "trace": "b2c3d4e5f6g7h8i9j0k1l2m3n4o5p6q7",
                        "status_code": 400
                    }""")));

        AsyncHttpClient client = AsyncHttpClient.builder().httpClient(HttpClient.newHttpClient()).build();

        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create("http://localhost:%s/test-400".formatted(wireMock.getPort())))
            .GET()
            .build();

        HttpResponse.BodyHandler<String> handler = HttpResponse.BodyHandlers.ofString();

        CompletionException ex = assertThrows(CompletionException.class, () -> client.send(request, handler).join());
        assertEquals(InvalidInputArgumentException.class, ex.getCause().getClass());
        assertTrue(ex.getMessage().contains("invalid_input_argument"));
    }

    @Test
    void should_map_invalid_request_entity_exception() {

        wireMock.stubFor(get(urlEqualTo("/test-422"))
            .willReturn(aResponse()
                .withStatus(422)
                .withHeader("Content-Type", "application/json")
                .withBody("""
                    {
                        "errors": [
                            {
                                "code": "invalid_request_entity",
                                "message": "The request entity is invalid",
                                "more_info": "https://cloud.ibm.com/apidocs/watsonx-ai#text-chat"
                            }
                        ],
                        "trace": "c3d4e5f6g7h8i9j0k1l2m3n4o5p6q7r8",
                        "status_code": 422
                    }""")));

        AsyncHttpClient client = AsyncHttpClient.builder().httpClient(HttpClient.newHttpClient()).build();

        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create("http://localhost:%s/test-422".formatted(wireMock.getPort())))
            .GET()
            .build();

        HttpResponse.BodyHandler<String> handler = HttpResponse.BodyHandlers.ofString();

        CompletionException ex = assertThrows(CompletionException.class, () -> client.send(request, handler).join());
        assertEquals(InvalidRequestEntityException.class, ex.getCause().getClass());
        assertTrue(ex.getMessage().contains("invalid_request_entity"));
    }

    @Test
    void should_map_json_type_error_exception() {

        wireMock.stubFor(get(urlEqualTo("/test-400-json-type"))
            .willReturn(aResponse()
                .withStatus(400)
                .withHeader("Content-Type", "application/json")
                .withBody("""
                    {
                        "errors": [
                            {
                                "code": "json_type_error",
                                "message": "JSON type error occurred",
                                "more_info": "https://cloud.ibm.com/apidocs/watsonx-ai#text-chat"
                            }
                        ],
                        "trace": "d4e5f6g7h8i9j0k1l2m3n4o5p6q7r8s9",
                        "status_code": 400
                    }""")));

        AsyncHttpClient client = AsyncHttpClient.builder().httpClient(HttpClient.newHttpClient()).build();

        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create("http://localhost:%s/test-400-json-type".formatted(wireMock.getPort())))
            .GET()
            .build();

        HttpResponse.BodyHandler<String> handler = HttpResponse.BodyHandlers.ofString();

        CompletionException ex = assertThrows(CompletionException.class, () -> client.send(request, handler).join());
        assertEquals(JsonTypeErrorException.class, ex.getCause().getClass());
        assertTrue(ex.getMessage().contains("json_type_error"));
    }

    @Test
    void should_map_json_validation_error_exception() {

        wireMock.stubFor(get(urlEqualTo("/test-400-json-validation"))
            .willReturn(aResponse()
                .withStatus(400)
                .withHeader("Content-Type", "application/json")
                .withBody("""
                    {
                        "errors": [
                            {
                                "code": "json_validation_error",
                                "message": "JSON validation failed",
                                "more_info": "https://cloud.ibm.com/apidocs/watsonx-ai#text-chat"
                            }
                        ],
                        "trace": "e5f6g7h8i9j0k1l2m3n4o5p6q7r8s9t0",
                        "status_code": 400
                    }""")));

        AsyncHttpClient client = AsyncHttpClient.builder().httpClient(HttpClient.newHttpClient()).build();

        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create("http://localhost:%s/test-400-json-validation".formatted(wireMock.getPort())))
            .GET()
            .build();

        HttpResponse.BodyHandler<String> handler = HttpResponse.BodyHandlers.ofString();

        CompletionException ex = assertThrows(CompletionException.class, () -> client.send(request, handler).join());
        assertEquals(JsonValidationErrorException.class, ex.getCause().getClass());
        assertTrue(ex.getMessage().contains("json_validation_error"));
    }

    @Test
    void should_map_model_not_supported_exception() {

        wireMock.stubFor(get(urlEqualTo("/test-400-model"))
            .willReturn(aResponse()
                .withStatus(400)
                .withHeader("Content-Type", "application/json")
                .withBody("""
                    {
                        "errors": [
                            {
                                "code": "model_not_supported",
                                "message": "The requested model is not supported",
                                "more_info": "https://cloud.ibm.com/apidocs/watsonx-ai#text-chat"
                            }
                        ],
                        "trace": "f6g7h8i9j0k1l2m3n4o5p6q7r8s9t0u1",
                        "status_code": 400
                    }""")));

        AsyncHttpClient client = AsyncHttpClient.builder().httpClient(HttpClient.newHttpClient()).build();

        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create("http://localhost:%s/test-400-model".formatted(wireMock.getPort())))
            .GET()
            .build();

        HttpResponse.BodyHandler<String> handler = HttpResponse.BodyHandlers.ofString();

        CompletionException ex = assertThrows(CompletionException.class, () -> client.send(request, handler).join());
        assertEquals(ModelNotSupportedException.class, ex.getCause().getClass());
        assertTrue(ex.getMessage().contains("model_not_supported"));
    }

    @Test
    void should_map_model_no_support_for_function_exception() {

        wireMock.stubFor(get(urlEqualTo("/test-400-function"))
            .willReturn(aResponse()
                .withStatus(400)
                .withHeader("Content-Type", "application/json")
                .withBody("""
                    {
                        "errors": [
                            {
                                "code": "model_no_support_for_function",
                                "message": "The model does not support the requested function",
                                "more_info": "https://cloud.ibm.com/apidocs/watsonx-ai#text-chat"
                            }
                        ],
                        "trace": "g7h8i9j0k1l2m3n4o5p6q7r8s9t0u1v2",
                        "status_code": 400
                    }""")));

        AsyncHttpClient client = AsyncHttpClient.builder().httpClient(HttpClient.newHttpClient()).build();

        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create("http://localhost:%s/test-400-function".formatted(wireMock.getPort())))
            .GET()
            .build();

        HttpResponse.BodyHandler<String> handler = HttpResponse.BodyHandlers.ofString();

        CompletionException ex = assertThrows(CompletionException.class, () -> client.send(request, handler).join());
        assertEquals(ModelNoSupportForFunctionException.class, ex.getCause().getClass());
        assertTrue(ex.getMessage().contains("model_no_support_for_function"));
    }

    @Test
    void should_map_token_quota_reached_exception() {

        wireMock.stubFor(get(urlEqualTo("/test-429"))
            .willReturn(aResponse()
                .withStatus(429)
                .withHeader("Content-Type", "application/json")
                .withBody("""
                    {
                        "errors": [
                            {
                                "code": "token_quota_reached",
                                "message": "Token quota has been reached",
                                "more_info": "https://cloud.ibm.com/apidocs/watsonx-ai#text-chat"
                            }
                        ],
                        "trace": "h8i9j0k1l2m3n4o5p6q7r8s9t0u1v2w3",
                        "status_code": 429
                    }""")));

        AsyncHttpClient client = AsyncHttpClient.builder().httpClient(HttpClient.newHttpClient()).build();

        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create("http://localhost:%s/test-429".formatted(wireMock.getPort())))
            .GET()
            .build();

        HttpResponse.BodyHandler<String> handler = HttpResponse.BodyHandlers.ofString();

        CompletionException ex = assertThrows(CompletionException.class, () -> client.send(request, handler).join());
        assertEquals(TokenQuotaReachedException.class, ex.getCause().getClass());
        assertTrue(ex.getMessage().contains("token_quota_reached"));
    }

    @Test
    void should_map_user_authorization_failed_exception() {

        wireMock.stubFor(get(urlEqualTo("/test-403-user"))
            .willReturn(aResponse()
                .withStatus(403)
                .withHeader("Content-Type", "application/json")
                .withBody("""
                    {
                        "errors": [
                            {
                                "code": "user_authorization_failed",
                                "message": "User authorization failed",
                                "more_info": "https://cloud.ibm.com/apidocs/watsonx-ai#text-chat"
                            }
                        ],
                        "trace": "i9j0k1l2m3n4o5p6q7r8s9t0u1v2w3x4",
                        "status_code": 403
                    }""")));

        AsyncHttpClient client = AsyncHttpClient.builder().httpClient(HttpClient.newHttpClient()).build();

        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create("http://localhost:%s/test-403-user".formatted(wireMock.getPort())))
            .GET()
            .build();

        HttpResponse.BodyHandler<String> handler = HttpResponse.BodyHandlers.ofString();

        CompletionException ex = assertThrows(CompletionException.class, () -> client.send(request, handler).join());
        assertEquals(UserAuthorizationFailedException.class, ex.getCause().getClass());
        assertTrue(ex.getMessage().contains("user_authorization_failed"));
    }

    @Test
    void should_rethrow_generic_exception_without_mapping() {

        wireMock.stubFor(get(urlEqualTo("/test"))
            .willReturn(aResponse()
                .withStatus(500)
                .withHeader("Content-Type", "application/json")
                .withBody("""
                    {
                        "errors": [
                            {
                                "code": "exception_that_doesn_t_exist",
                                "message": "User authorization failed",
                                "more_info": "https://cloud.ibm.com/apidocs/watsonx-ai#text-chat"
                            }
                        ],
                        "trace": "i9j0k1l2m3n4o5p6q7r8s9t0u1v2w3x4",
                        "status_code": 500
                    }""")));

        AsyncHttpClient client = AsyncHttpClient.builder().httpClient(HttpClient.newHttpClient()).build();

        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create("http://localhost:%s/test".formatted(wireMock.getPort())))
            .GET()
            .build();

        HttpResponse.BodyHandler<String> handler = HttpResponse.BodyHandlers.ofString();

        CompletionException ex = assertThrows(CompletionException.class, () -> client.send(request, handler).join());
        assertEquals(WatsonxException.class, ex.getCause().getClass());
        assertTrue(ex.getMessage().contains("exception_that_doesn_t_exist"));
    }

    @Test
    void should_cancel_active_transport_through_authentication_retries_and_logging() throws Exception {
        var authenticator = mock(Authenticator.class);
        when(authenticator.tokenAsync()).thenReturn(completedFuture("token"));
        when(authenticator.scheme()).thenReturn("Bearer");
        var pending = new CompletableFuture<HttpResponse<String>>();
        var entered = new CountDownLatch(1);
        when(httpClient.sendAsync(any(), any(BodyHandler.class))).thenAnswer(invocation -> {
            entered.countDown();
            return pending;
        });
        var client = HttpClientFactory.createAsync(authenticator, httpClient, LogMode.BOTH);

        var response = client.send(cancellationRequest, BodyHandlers.ofString());
        assertTrue(entered.await(3, TimeUnit.SECONDS));

        assertTrue(response.cancel(true));

        assertThrows(CancellationException.class, () -> pending.get(3, TimeUnit.SECONDS));
        assertTrue(response.isCancelled());
        verify(httpClient, times(1)).sendAsync(any(), any(BodyHandler.class));
    }

    @Test
    void should_not_send_after_cancelled_authentication_or_cancel_a_shared_token() throws Exception {
        var token = new CompletableFuture<String>();
        var authenticator = mock(Authenticator.class);
        when(authenticator.tokenAsync()).thenReturn(token);
        when(authenticator.scheme()).thenReturn("Bearer");
        when(httpClient.sendAsync(any(), any(BodyHandler.class))).thenReturn(completedFuture(httpResponse));
        var client = HttpClientFactory.createAsync(authenticator, httpClient, LogMode.DISABLED);

        var enteredCallback = new CountDownLatch(1);
        var releaseCallback = new CountDownLatch(1);
        var worker = Executors.newSingleThreadExecutor();
        try {
            var cancelled = client.send(cancellationRequest, BodyHandlers.ofString());
            var independent = client.send(cancellationRequest, BodyHandlers.ofString());
            cancelled.whenComplete((ignored, error) -> {
                enteredCallback.countDown();
                assertDoesNotThrow(() -> releaseCallback.await());
            });
            var cancelling = worker.submit(() -> cancelled.cancel(true));
            assertTrue(enteredCallback.await(5, TimeUnit.SECONDS));
            assertTrue(cancelled.isCancelled());
            assertFalse(token.isDone());

            token.complete("shared-token");

            assertSame(httpResponse, independent.get(5, TimeUnit.SECONDS));
            verify(httpClient, times(1)).sendAsync(any(), any(BodyHandler.class));
            releaseCallback.countDown();
            assertTrue(cancelling.get(5, TimeUnit.SECONDS));
        } finally {
            releaseCallback.countDown();
            worker.shutdownNow();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void should_cancel_only_the_request_waiter_when_using_a_built_in_authenticator(boolean cp4d) throws Exception {
        Authenticator authenticator = cp4d ? mock(CP4DAuthenticator.class) : mock(IBMCloudAuthenticator.class);
        var abandonedToken = new CompletableFuture<String>();
        var independentToken = new CompletableFuture<String>();
        when(authenticator.tokenAsync()).thenReturn(abandonedToken, independentToken);
        when(authenticator.scheme()).thenReturn("Bearer");
        when(httpClient.sendAsync(any(), any(BodyHandler.class))).thenReturn(completedFuture(httpResponse));
        var client = HttpClientFactory.createAsync(authenticator, httpClient, LogMode.DISABLED);

        var cancelled = client.send(cancellationRequest, BodyHandlers.ofString());
        var independent = client.send(cancellationRequest, BodyHandlers.ofString());
        assertTrue(cancelled.cancel(true));

        assertTrue(abandonedToken.isCancelled());
        assertFalse(independentToken.isDone());
        independentToken.complete("token");
        assertSame(httpResponse, independent.get(5, TimeUnit.SECONDS));
        verify(httpClient).sendAsync(any(), any(BodyHandler.class));
    }

    @Test
    void should_cancel_only_the_requested_transport() throws Exception {
        var first = new CompletableFuture<HttpResponse<String>>();
        var second = new CompletableFuture<HttpResponse<String>>();
        when(httpClient.sendAsync(any(), any(BodyHandler.class))).thenReturn(first, second);
        var client = AsyncHttpClient.builder().httpClient(httpClient).build();

        var cancelled = client.send(cancellationRequest, BodyHandlers.ofString());
        var independent = client.send(cancellationRequest, BodyHandlers.ofString());
        assertTrue(cancelled.cancel(false));

        assertTrue(first.isCancelled());
        assertFalse(second.isDone());
        second.complete(httpResponse);
        assertSame(httpResponse, independent.get(3, TimeUnit.SECONDS));
        assertFalse(independent.cancel(true));
    }

    @Test
    void should_not_send_when_cancelled_before_logging_finishes() throws Exception {
        BlockingQueue<Runnable> tasks = new LinkedBlockingQueue<>();
        Executor executor = tasks::add;
        try (var executors = mockStatic(ExecutorProvider.class)) {
            executors.when(ExecutorProvider::ioExecutor).thenReturn(executor);
            var client = AsyncHttpClient.builder().httpClient(httpClient)
                .interceptor(new LoggerInterceptor(LogMode.DISABLED)).build();

            var response = client.send(cancellationRequest, BodyHandlers.ofString());
            assertTrue(response.cancel(true));
            var task = tasks.poll(3, TimeUnit.SECONDS);
            assertNotNull(task);
            task.run();

            assertTrue(response.isCancelled());
            verify(httpClient, never()).sendAsync(any(), any(BodyHandler.class));
        }
    }

    @Test
    void should_cancel_transport_registered_after_cancellation() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var pending = new CompletableFuture<HttpResponse<String>>();
        var worker = Executors.newSingleThreadExecutor();
        when(httpClient.sendAsync(any(), any(BodyHandler.class))).thenAnswer(invocation -> {
            entered.countDown();
            assertTrue(release.await(3, TimeUnit.SECONDS));
            return pending;
        });
        var client = AsyncHttpClient.builder().httpClient(httpClient).interceptor(new AsyncHttpInterceptor() {
            @Override
            public <T> CompletableFuture<HttpResponse<T>> intercept(HttpRequest request, BodyHandler<T> handler, int index, AsyncChain chain) {
                return completedFuture(null).thenComposeAsync(ignored -> chain.proceed(request, handler), worker);
            }
        }).build();

        try {
            var response = client.send(cancellationRequest, BodyHandlers.ofString());
            assertTrue(entered.await(3, TimeUnit.SECONDS));
            assertTrue(response.cancel(true));
            release.countDown();

            assertThrows(CancellationException.class, () -> pending.get(3, TimeUnit.SECONDS));
            assertTrue(response.isCancelled());
            verify(httpClient, times(1)).sendAsync(any(), any(BodyHandler.class));
        } finally {
            release.countDown();
            worker.shutdownNow();
        }
    }

    @Test
    void should_cancel_transport_and_other_cleanups_when_a_cleanup_throws() {
        var pending = new CompletableFuture<HttpResponse<String>>();
        var cleanups = new AtomicInteger();
        var cleanupFailure = new AssertionError("broken interceptor cleanup");
        when(httpClient.sendAsync(any(), any(BodyHandler.class))).thenReturn(pending);
        var client = AsyncHttpClient.builder().httpClient(httpClient).interceptor(new AsyncHttpInterceptor() {
            @Override
            public <T> CompletableFuture<HttpResponse<T>> intercept(HttpRequest request, BodyHandler<T> handler, int index, AsyncChain chain) {
                chain.onCancellation(() -> {
                    throw cleanupFailure;
                });
                chain.onCancellation(cleanups::incrementAndGet);
                return chain.proceed(request, handler);
            }
        }).build();

        var response = client.send(cancellationRequest, BodyHandlers.ofString());
        var logger = (Logger) LogManager.getLogger(AsyncHttpClient.class);
        var warnings = new ArrayList<LogEvent>();
        var appender = new AbstractAppender("cancellation-cleanup-warnings", null, null, true, null) {
            @Override
            public void append(LogEvent event) {
                warnings.add(event.toImmutable());
            }
        };
        appender.start();
        logger.addAppender(appender);

        try {
            assertTrue(response.cancel(true));

            assertTrue(pending.isCancelled());
            assertEquals(1, cleanups.get());
            assertThrows(CancellationException.class, response::join);
            assertEquals(1, warnings.size());
            var warning = warnings.get(0);
            assertEquals(Level.WARN, warning.getLevel());
            assertEquals("Cancellation cleanup failed", warning.getMessage().getFormattedMessage());
            assertNotNull(warning.getThrown());
            assertSame(cleanupFailure, warning.getThrown().getCause());
        } finally {
            logger.removeAppender(appender);
            appender.stop();
        }
    }

    @Test
    void should_run_each_cleanup_once_when_registered_during_cancellation() throws Exception {
        var pending = new CompletableFuture<HttpResponse<String>>();
        var captured = new CompletableFuture<AsyncHttpInterceptor.AsyncChain>();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var cleanups = new AtomicInteger();
        var lateCleanups = new AtomicInteger();
        var failingCleanups = new AtomicInteger();
        var worker = Executors.newSingleThreadExecutor();
        when(httpClient.sendAsync(any(), any(BodyHandler.class))).thenReturn(pending);
        var client = AsyncHttpClient.builder().httpClient(httpClient).interceptor(new AsyncHttpInterceptor() {
            @Override
            public <T> CompletableFuture<HttpResponse<T>> intercept(HttpRequest request, BodyHandler<T> handler, int index, AsyncChain chain) {
                chain.onCancellation(() -> {
                    cleanups.incrementAndGet();
                    entered.countDown();
                    assertTrue(assertDoesNotThrow(() -> release.await(3, TimeUnit.SECONDS)));
                });
                captured.complete(chain);
                return chain.proceed(request, handler);
            }
        }).build();

        try {
            var response = client.send(cancellationRequest, BodyHandlers.ofString());
            var chain = captured.get(3, TimeUnit.SECONDS);
            var cancelling = worker.submit(() -> response.cancel(true));
            assertTrue(entered.await(3, TimeUnit.SECONDS));
            assertFalse(cancelling.isDone());

            assertDoesNotThrow(() -> chain.onCancellation(() -> {
                failingCleanups.incrementAndGet();
                throw new IllegalStateException("broken late cleanup");
            }));
            chain.onCancellation(lateCleanups::incrementAndGet);
            response.cancel(false);
            release.countDown();
            assertTrue(cancelling.get(3, TimeUnit.SECONDS));
            response.cancel(true);

            assertTrue(pending.isCancelled());
            assertEquals(1, cleanups.get());
            assertEquals(1, failingCleanups.get());
            assertEquals(1, lateCleanups.get());
            assertThrows(CancellationException.class, response::join);
        } finally {
            release.countDown();
            worker.shutdownNow();
        }
    }
}
