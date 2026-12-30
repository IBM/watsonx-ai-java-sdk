/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.core;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.slf4j.event.Level.INFO;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandler;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configurator;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledInNativeImage;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import com.ibm.watsonx.ai.core.exception.WatsonxException;
import com.ibm.watsonx.ai.core.http.AsyncHttpClient;
import com.ibm.watsonx.ai.core.http.AsyncHttpInterceptor;
import com.ibm.watsonx.ai.core.http.interceptors.LoggerInterceptor;
import com.ibm.watsonx.ai.core.http.interceptors.LoggerInterceptor.LogMode;
import com.ibm.watsonx.ai.core.http.logging.HttpRequestLog;
import com.ibm.watsonx.ai.core.http.logging.HttpRequestLogger;
import com.ibm.watsonx.ai.core.http.logging.HttpResponseLog;
import com.ibm.watsonx.ai.core.http.logging.HttpResponseLogger;
import com.ibm.watsonx.ai.core.provider.ExecutorProvider;

@ExtendWith(MockitoExtension.class)
@DisabledInNativeImage
public class LoggerInterceptorTest {

    @Mock
    HttpClient httpClient;

    @Nested
    @SuppressWarnings("unchecked")
    class DefaultConstructor {

        @Test
        void should_log_headers_properly_with_masking() throws Exception {

            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .header("test-headers", "1")
                .header("test-headers", "2")
                .header("last-header", "last-header")
                .header("Authorization", "Bearer this_is_a_test_bearer_token_mask_it")
                .GET()
                .build();

            LoggerInterceptor interceptor = new LoggerInterceptor();
            LoggerInterceptor.Chain chain = mock(LoggerInterceptor.Chain.class);
            HttpResponse<String> response = mock(HttpResponse.class);
            BodyHandler<String> bodyHandler = BodyHandlers.ofString();

            when(response.body()).thenReturn("response");
            when(response.statusCode()).thenReturn(200);
            when(response.headers()).thenReturn(HttpHeaders.of(
                Map.of(
                    "headers", List.of("1", "2"),
                    "empty-header", List.of(),
                    "single-header", List.of("single")
                ),
                (k, v) -> true
            ));
            when(chain.proceed(request, bodyHandler)).thenReturn(response);

            assertDoesNotThrow(() -> interceptor.intercept(request, bodyHandler, 0, chain));
            verify(chain, times(1)).proceed(request, bodyHandler);
        }

        @Test
        void should_log_base64_body_correctly() throws Exception {

            String body = "data:image/png;base64,AAAAAAAAAAAAAAAABBBBBBBBBBBBBBBCCCCCCCCCCCCCCCDDDDDDDDDDDDDD";
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .POST(BodyPublishers.ofString(body))
                .build();

            LoggerInterceptor interceptor = new LoggerInterceptor();
            LoggerInterceptor.Chain chain = mock(LoggerInterceptor.Chain.class);
            HttpResponse<String> response = mock(HttpResponse.class);

            when(chain.proceed(request, BodyHandlers.ofString())).thenReturn(response);

            assertDoesNotThrow(() -> interceptor.intercept(request, HttpResponse.BodyHandlers.ofString(), 0, chain));
            verify(chain).proceed(any(), any());
        }

        @Test
        void should_truncate_base64_image_in_request_body() throws Exception {

            String fullPayload = "AAAAAAAAAAAAAAAABBBBBBBBBBBBBBBCCCCCCCCCCCCCCCDDDDDDDDDDDDDD";
            String body = "{\"type\":\"image_url\",\"image_url\":{\"url\":\"data:image/png;base64," + fullPayload + "\"}}";
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .header("Content-Type", "application/json")
                .POST(BodyPublishers.ofString(body))
                .build();

            List<String> logs = captureLogs(() -> {
                try {
                    LoggerInterceptor interceptor = new LoggerInterceptor(LogMode.REQUEST);
                    LoggerInterceptor.Chain chain = mock(LoggerInterceptor.Chain.class);
                    HttpResponse<String> response = mock(HttpResponse.class);
                    when(chain.proceed(request, BodyHandlers.ofString())).thenReturn(response);
                    interceptor.intercept(request, HttpResponse.BodyHandlers.ofString(), 0, chain);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });

            String requestLog = findLog(logs, "Request:");
            assertFalse(requestLog.contains(fullPayload), "Full base64 image payload must not appear in the log");
            assertTrue(requestLog.contains("AAAAAAAAAAAAAAA..."), () -> "Log must contain truncated image payload, but was: " + requestLog);
        }

        @Test
        void should_truncate_base64_audio_in_request_body() throws Exception {

            String fullPayload = "UklGRiQAAABXQVZFZm10IBAAAAABAAEAQB8AAEAfAAABAAgAZGF0YQAAAAA=";
            String body = "{\"type\":\"input_audio\",\"input_audio\":{\"format\":\"audio/wav\",\"data\":\"" + fullPayload + "\"}}";
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .header("Content-Type", "application/json")
                .POST(BodyPublishers.ofString(body))
                .build();

            List<String> logs = captureLogs(() -> {
                try {
                    LoggerInterceptor interceptor = new LoggerInterceptor(LogMode.REQUEST);
                    LoggerInterceptor.Chain chain = mock(LoggerInterceptor.Chain.class);
                    HttpResponse<String> response = mock(HttpResponse.class);
                    when(chain.proceed(request, BodyHandlers.ofString())).thenReturn(response);
                    interceptor.intercept(request, HttpResponse.BodyHandlers.ofString(), 0, chain);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });

            String requestLog = findLog(logs, "Request:");
            assertFalse(requestLog.contains(fullPayload), "Full base64 audio payload must not appear in the log");
            assertTrue(requestLog.contains("UklGRiQAAABXQVZ..."), () -> "Log must contain truncated audio payload, but was: " + requestLog);
        }

        @Test
        void should_log_json_body_when_content_type_is_json() throws Exception {

            String json = "{\"name\":\"Alan\",\"last_name\":\"Wake\"}";
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(BodyPublishers.ofString(json))
                .build();

            LoggerInterceptor interceptor = new LoggerInterceptor();
            LoggerInterceptor.Chain chain = mock(LoggerInterceptor.Chain.class);
            HttpResponse<String> response = mock(HttpResponse.class);

            when(response.statusCode()).thenReturn(404);
            when(response.body()).thenReturn(json);
            when(chain.proceed(request, BodyHandlers.ofString())).thenReturn(response);

            assertDoesNotThrow(() -> interceptor.intercept(request, HttpResponse.BodyHandlers.ofString(), 0, chain));
            verify(chain).proceed(any(), any());
        }

        @Test
        void should_log_non_json_body_even_with_json_content_type_header() throws Exception {

            String message = "This is clearly not a json";
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(BodyPublishers.ofString(message))
                .build();

            LoggerInterceptor interceptor = new LoggerInterceptor();
            LoggerInterceptor.Chain chain = mock(LoggerInterceptor.Chain.class);
            HttpResponse<String> response = mock(HttpResponse.class);

            when(response.statusCode()).thenReturn(404);
            when(response.body()).thenReturn(message);
            when(chain.proceed(request, BodyHandlers.ofString())).thenReturn(response);

            assertDoesNotThrow(() -> interceptor.intercept(request, HttpResponse.BodyHandlers.ofString(), 0, chain));
            verify(chain).proceed(any(), any());
        }

        @Test
        void should_log_text_body_with_text_content_type() throws Exception {

            String body = "Hello, world!";
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .header("Content-Type", "text/plain")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();

            LoggerInterceptor interceptor = new LoggerInterceptor();
            LoggerInterceptor.Chain chain = mock(LoggerInterceptor.Chain.class);
            HttpResponse<String> response = mock(HttpResponse.class);

            when(response.body()).thenReturn("response");
            when(response.statusCode()).thenReturn(200);
            when(response.headers()).thenReturn(null);
            when(chain.proceed(request, BodyHandlers.ofString())).thenReturn(response);

            assertDoesNotThrow(() -> interceptor.intercept(request, HttpResponse.BodyHandlers.ofString(), 0, chain));
            verify(chain).proceed(any(), any());
        }

        @Test
        void should_handle_null_response_body_when_logging() throws Exception {

            String body = "Hello, world!";
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .header("Content-Type", "text/plain")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();

            LoggerInterceptor interceptor = new LoggerInterceptor();
            LoggerInterceptor.Chain chain = mock(LoggerInterceptor.Chain.class);
            HttpResponse<String> response = mock(HttpResponse.class);

            when(response.body()).thenReturn(null);
            when(response.statusCode()).thenReturn(204);
            when(response.headers()).thenReturn(null);
            when(chain.proceed(request, BodyHandlers.ofString())).thenReturn(response);

            assertDoesNotThrow(() -> interceptor.intercept(request, HttpResponse.BodyHandlers.ofString(), 0, chain));
            verify(chain).proceed(any(), any());
        }

        @Test
        void should_log_byte_array_response_body() throws Exception {

            String body = "Hello, world!";
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();

            LoggerInterceptor interceptor = new LoggerInterceptor();
            LoggerInterceptor.Chain chain = mock(LoggerInterceptor.Chain.class);
            HttpResponse<byte[]> response = mock(HttpResponse.class);

            when(response.body()).thenReturn("This is a byte response".getBytes());
            when(response.statusCode()).thenReturn(200);
            when(chain.proceed(request, BodyHandlers.ofByteArray())).thenReturn(response);

            var result = assertDoesNotThrow(
                () -> interceptor.intercept(request, HttpResponse.BodyHandlers.ofByteArray(), 0, chain));
            assertEquals("This is a byte response", new String(result.body()));
            verify(chain).proceed(any(), any());
        }

        @Test
        void should_log_input_stream_response_body() throws Exception {

            InputStream requestBody = new ByteArrayInputStream("Hello, world!".getBytes());
            InputStream responseBody = new ByteArrayInputStream("Hello!".getBytes());

            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .POST(HttpRequest.BodyPublishers.ofInputStream(() -> requestBody))
                .build();

            LoggerInterceptor interceptor = new LoggerInterceptor();
            LoggerInterceptor.Chain chain = mock(LoggerInterceptor.Chain.class);
            HttpResponse<InputStream> response = mock(HttpResponse.class);

            when(response.body()).thenReturn(responseBody);
            when(response.statusCode()).thenReturn(200);
            when(chain.proceed(request, BodyHandlers.ofInputStream())).thenReturn(response);

            var result = assertDoesNotThrow(
                () -> interceptor.intercept(request, HttpResponse.BodyHandlers.ofInputStream(), 0, chain));
            assertEquals(responseBody, result.body());
            verify(chain).proceed(any(), any());
        }

        @Test
        void should_log_file_response_body() throws Exception {

            Path path = Path.of(getClass().getClassLoader().getResource("test.txt").toURI());
            BodyHandler<Path> bodyHandler = HttpResponse.BodyHandlers.ofFile(path);
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .POST(HttpRequest.BodyPublishers.ofFile(path))
                .build();

            LoggerInterceptor interceptor = new LoggerInterceptor();
            LoggerInterceptor.Chain chain = mock(LoggerInterceptor.Chain.class);
            HttpResponse<Path> response = mock(HttpResponse.class);

            when(response.body()).thenReturn(path);
            when(response.statusCode()).thenReturn(200);
            when(chain.proceed(request, bodyHandler)).thenReturn(response);

            var result = assertDoesNotThrow(
                () -> interceptor.intercept(request, bodyHandler, 0, chain));
            assertEquals("This is a test file.", Files.readString(result.body()));
            verify(chain).proceed(any(), any());
        }

        @Test
        void should_log_stream_of_lines_response() throws Exception {

            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .header("my-header", "header")
                .POST(BodyPublishers.noBody())
                .build();

            Stream<String> lines = Stream.of("line one", "line two", "line three");

            HttpResponse<Stream<String>> response = mock(HttpResponse.class);
            when(response.body()).thenReturn(lines);
            when(response.statusCode()).thenReturn(200);
            when(response.headers()).thenReturn(HttpHeaders.of(Map.of(), (k, v) -> true));

            LoggerInterceptor.Chain chain = mock(LoggerInterceptor.Chain.class);
            when(chain.proceed(request, BodyHandlers.ofLines())).thenReturn(response);

            LoggerInterceptor interceptor = new LoggerInterceptor();

            var result = assertDoesNotThrow(
                () -> interceptor.intercept(request, HttpResponse.BodyHandlers.ofLines(), 0, chain));

            assertEquals(result.body(), lines);
            verify(chain).proceed(any(), any());
        }

        @Test
        void should_log_async_requests_and_responses() throws Exception {

            String body = "Hello, world!";
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .header("Content-Type", "text/plain")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();

            LoggerInterceptor interceptor = new LoggerInterceptor();
            LoggerInterceptor.AsyncChain chain = mock(LoggerInterceptor.AsyncChain.class);
            HttpResponse<String> response = mock(HttpResponse.class);

            when(response.body()).thenReturn("response");
            when(response.statusCode()).thenReturn(200);
            when(response.headers()).thenReturn(null);
            when(chain.proceed(eq(request), eq(BodyHandlers.ofString()))).thenReturn(completedFuture(response));

            assertDoesNotThrow(() -> interceptor
                .intercept(request, HttpResponse.BodyHandlers.ofString(), 0, chain).get());
            verify(chain).proceed(any(), any());
        }

        @Test
        @MockitoSettings(strictness = Strictness.LENIENT)
        void should_use_correct_executors() throws Exception {

            var threadNames = new ArrayList<>();

            var mockHttpResponse = mock(HttpResponse.class);
            when(httpClient.sendAsync(any(), any(BodyHandler.class))).thenReturn(completedFuture(mockHttpResponse));
            when(httpClient.executor()).thenReturn(Optional.of(ExecutorProvider.ioExecutor()));

            LoggerInterceptor interceptor = new LoggerInterceptor();

            var client = AsyncHttpClient.builder()
                .httpClient(httpClient)
                .interceptor(interceptor)
                .interceptor(new AsyncHttpInterceptor() {
                    @Override
                    public <T> CompletableFuture<HttpResponse<T>> intercept(HttpRequest request, BodyHandler<T> bodyHandler,
                        int index, AsyncChain chain) {
                        return chain.proceed(request, bodyHandler)
                            .thenApplyAsync(r -> {
                                threadNames.add(Thread.currentThread().getName());
                                return r;
                            }, ExecutorProvider.cpuExecutor())
                            .thenApplyAsync(r -> {
                                threadNames.add(Thread.currentThread().getName());
                                return r;
                            }, ExecutorProvider.ioExecutor());
                    }
                }).build();

            client.send(HttpRequest.newBuilder()
                .uri(URI.create("https://test.com"))
                .GET().build(), BodyHandlers.ofString())
                .get(3, TimeUnit.SECONDS);

            assertEquals(2, threadNames.size());
            assertTrue(String.valueOf(threadNames.get(0)).startsWith("ForkJoinPool.commonPool-worker-"));
            assertTrue(String.valueOf(threadNames.get(1)).startsWith("http-io-"));
        }
    }

    @Nested
    @SuppressWarnings("unchecked")
    class Request {

        @Test
        void should_log_only_request_when_log_mode_is_request() throws Exception {

            String body = "Hello, world!";
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .header("Content-Type", "text/plain")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();

            LoggerInterceptor interceptor = new LoggerInterceptor(LogMode.REQUEST);
            LoggerInterceptor.Chain chain = mock(LoggerInterceptor.Chain.class);
            HttpResponse<String> response = mock(HttpResponse.class);

            when(chain.proceed(request, BodyHandlers.ofString())).thenReturn(response);

            assertDoesNotThrow(() -> interceptor.intercept(request, HttpResponse.BodyHandlers.ofString(), 0, chain));
            verify(chain).proceed(any(), any());
        }
    }

    @Nested
    @SuppressWarnings("unchecked")
    public class Response {

        @Test
        void should_log_only_response_when_log_mode_is_response() throws Exception {

            String body = "Hello, world!";
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .header("Content-Type", "text/plain")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();

            LoggerInterceptor interceptor = new LoggerInterceptor(LogMode.RESPONSE);
            LoggerInterceptor.Chain chain = mock(LoggerInterceptor.Chain.class);
            HttpResponse<String> response = mock(HttpResponse.class);

            when(response.body()).thenReturn("response");
            when(response.statusCode()).thenReturn(200);
            when(chain.proceed(request, BodyHandlers.ofString())).thenReturn(response);
            when(chain.proceed(request, BodyHandlers.ofString())).thenReturn(response);

            assertDoesNotThrow(() -> interceptor.intercept(request, HttpResponse.BodyHandlers.ofString(), 0, chain));
            verify(chain).proceed(any(), any());
        }
    }

    @Nested
    class LogModeConstructor {

        @Test
        void should_construct_with_all_log_modes() {
            assertDoesNotThrow(() -> new LoggerInterceptor(LogMode.BOTH));
            assertDoesNotThrow(() -> new LoggerInterceptor(LogMode.REQUEST));
            assertDoesNotThrow(() -> new LoggerInterceptor(LogMode.RESPONSE));
            assertDoesNotThrow(() -> new LoggerInterceptor(LogMode.DISABLED));
            assertDoesNotThrow(() -> new LoggerInterceptor((LogMode) null));
        }

        @Test
        void log_mode_of_should_return_correct_mode_for_all_flag_combinations() {
            assertEquals(LogMode.BOTH, LogMode.of(true, true));
            assertEquals(LogMode.REQUEST, LogMode.of(true, false));
            assertEquals(LogMode.RESPONSE, LogMode.of(false, true));
            assertEquals(LogMode.DISABLED, LogMode.of(false, false));
        }

        @Test
        void should_complete_exceptionally_and_log_watsonx_exception_in_async_intercept() throws Exception {
            LoggerInterceptor interceptor = new LoggerInterceptor(LogMode.BOTH);
            HttpRequest request = HttpRequest.newBuilder(URI.create("https://example.com"))
                .header("Watsonx-AI-SDK-Request-Id", "req-1")
                .GET()
                .build();

            AsyncHttpInterceptor.AsyncChain chain = mock(AsyncHttpInterceptor.AsyncChain.class);
            CompletableFuture<HttpResponse<String>> failed = new CompletableFuture<>();
            failed.completeExceptionally(new WatsonxException("auth error", 401, null));
            when(chain.proceed(any(), any())).thenAnswer(inv -> failed);

            CompletableFuture<HttpResponse<String>> result =
                interceptor.intercept(request, BodyHandlers.ofString(), 0, chain);

            assertThrows(Exception.class, () -> result.get(3, TimeUnit.SECONDS));
        }

        @Test
        void should_complete_exceptionally_and_log_plain_exception_in_async_intercept() throws Exception {
            LoggerInterceptor interceptor = new LoggerInterceptor(LogMode.BOTH);
            HttpRequest request = HttpRequest.newBuilder(URI.create("https://example.com"))
                .header("Watsonx-AI-SDK-Request-Id", "req-2")
                .GET()
                .build();

            AsyncHttpInterceptor.AsyncChain chain = mock(AsyncHttpInterceptor.AsyncChain.class);
            CompletableFuture<HttpResponse<String>> failed = new CompletableFuture<>();
            failed.completeExceptionally(new RuntimeException("plain error"));
            when(chain.proceed(any(), any())).thenAnswer(inv -> failed);

            CompletableFuture<HttpResponse<String>> result =
                interceptor.intercept(request, BodyHandlers.ofString(), 0, chain);

            assertThrows(Exception.class, () -> result.get(3, TimeUnit.SECONDS));
        }
    }

    @Nested
    @SuppressWarnings("unchecked")
    class Both {

        @Test
        void should_log_both_request_and_response_when_log_mode_is_both() throws Exception {

            String body = "Hello, world!";
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .header("Content-Type", "text/plain")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();

            LoggerInterceptor interceptor = new LoggerInterceptor(LogMode.BOTH);
            LoggerInterceptor.Chain chain = mock(LoggerInterceptor.Chain.class);
            HttpResponse<String> response = mock(HttpResponse.class);

            when(response.body()).thenReturn("response");
            when(response.statusCode()).thenReturn(200);
            when(response.headers()).thenReturn(null);
            when(chain.proceed(request, BodyHandlers.ofString())).thenReturn(response);

            assertDoesNotThrow(() -> interceptor.intercept(request, HttpResponse.BodyHandlers.ofString(), 0, chain));
            verify(chain).proceed(any(), any());
        }
    }

    @Nested
    @SuppressWarnings("unchecked")
    class Masking {

        @Test
        void should_mask_apikey_in_form_urlencoded_request_body() throws Exception {

            String body = "grant_type=urn%3Aibm%3Aparams%3Aoauth%3Agrant-type%3Aapikey&apikey=MY_SUPER_SECRET_KEY";
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(BodyPublishers.ofString(body))
                .build();

            List<String> logs = captureLogs(() -> intercept(new LoggerInterceptor(LogMode.REQUEST), request));

            String requestLog = findLog(logs, "Request:");
            assertFalse(requestLog.contains("MY_SUPER_SECRET_KEY"), "API key must not be logged in clear text");
            assertTrue(requestLog.contains("apikey=***"), () -> "API key must be masked, but was: " + requestLog);
        }

        @Test
        void should_mask_password_in_form_urlencoded_request_body() throws Exception {

            String body = "grant_type=password&username=admin&password=MY_SUPER_SECRET_PWD&scope=openid";
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(BodyPublishers.ofString(body))
                .build();

            List<String> logs = captureLogs(() -> intercept(new LoggerInterceptor(LogMode.REQUEST), request));

            String requestLog = findLog(logs, "Request:");
            assertFalse(requestLog.contains("MY_SUPER_SECRET_PWD"), "Password must not be logged in clear text");
            assertTrue(requestLog.contains("password=***"), () -> "Password must be masked, but was: " + requestLog);
        }

        @Test
        void should_mask_apikey_in_json_request_body() throws Exception {

            String body = "{\"apikey\":\"MY_SUPER_SECRET_KEY\"}";
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .header("Content-Type", "application/json")
                .POST(BodyPublishers.ofString(body))
                .build();

            List<String> logs = captureLogs(() -> intercept(new LoggerInterceptor(LogMode.REQUEST), request));

            String requestLog = findLog(logs, "Request:");
            assertFalse(requestLog.contains("MY_SUPER_SECRET_KEY"), "API key must not be logged in clear text");
            assertTrue(requestLog.contains("\"***\""), () -> "API key must be masked, but was: " + requestLog);
        }

        @Test
        void should_mask_access_token_in_json_response_body() throws Exception {

            // This is the shape of the token endpoint response.
            String responseBody = "{\"access_token\":\"MY_SUPER_SECRET_TOKEN\",\"expiration\":123}";
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .GET()
                .build();

            HttpResponse<String> response = mock(HttpResponse.class);
            when(response.body()).thenReturn(responseBody);
            when(response.statusCode()).thenReturn(200);
            when(response.headers()).thenReturn(HttpHeaders.of(
                Map.of("Content-Type", List.of("application/json")), (k, v) -> true));

            List<String> logs = captureLogs(() -> intercept(new LoggerInterceptor(LogMode.RESPONSE), request, response));

            String responseLog = findLog(logs, "Response:");
            assertFalse(responseLog.contains("MY_SUPER_SECRET_TOKEN"), "Access token must not be logged in clear text");
            assertTrue(responseLog.contains("\"***\""), () -> "Access token must be masked, but was: " + responseLog);
        }

        @Test
        void should_not_log_anything_when_log_mode_is_disabled() throws Exception {

            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(BodyPublishers.ofString("apikey=MY_SUPER_SECRET_KEY"))
                .build();

            List<String> logs = captureLogs(() -> intercept(new LoggerInterceptor(LogMode.DISABLED), request));

            assertTrue(logs.isEmpty(), () -> "Nothing should be logged when disabled, but was: " + logs);
        }

        @Test
        void should_not_read_body_when_info_level_is_disabled() throws Exception {

            // Logging is enabled on the interceptor, but the log level is raised above INFO: the
            // interceptor must short-circuit and avoid reading/masking the body altogether.
            AtomicBoolean bodyRead = new AtomicBoolean(false);
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(trackingPublisher("apikey=MY_SUPER_SECRET_KEY", bodyRead))
                .build();

            String loggerName = LoggerInterceptor.class.getName();
            Configurator.setLevel(loggerName, Level.WARN);
            try {
                List<String> logs = captureLogs(() -> intercept(new LoggerInterceptor(LogMode.REQUEST), request));
                assertTrue(logs.isEmpty(), () -> "Nothing should be logged when INFO is disabled, but was: " + logs);
                assertFalse(bodyRead.get(), "Request body must not be read when INFO level is disabled");
            } finally {
                Configurator.setLevel(loggerName, Level.INFO);
            }
        }

        private HttpResponse<String> intercept(LoggerInterceptor interceptor, HttpRequest request) {
            HttpResponse<String> response = mock(HttpResponse.class);
            return intercept(interceptor, request, response);
        }

        private HttpResponse<String> intercept(LoggerInterceptor interceptor, HttpRequest request, HttpResponse<String> response) {
            try {
                LoggerInterceptor.Chain chain = mock(LoggerInterceptor.Chain.class);
                BodyHandler<String> bodyHandler = BodyHandlers.ofString();
                when(chain.proceed(request, bodyHandler)).thenReturn(response);
                return interceptor.intercept(request, bodyHandler, 0, chain);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
    }

    @Nested
    @SuppressWarnings("unchecked")
    class CustomLogger {

        @Test
        void should_invoke_custom_request_logger_with_masked_body() throws Exception {

            HttpRequestLogger requestLogger = mock(HttpRequestLogger.class);
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .header("Content-Type", "application/json")
                .POST(BodyPublishers.ofString("{\"apikey\":\"MY_SUPER_SECRET_KEY\"}"))
                .build();

            var interceptor =
                new LoggerInterceptor(LogMode.REQUEST, requestLogger, org.slf4j.event.Level.INFO, null, org.slf4j.event.Level.INFO);
            intercept(interceptor, request);

            ArgumentCaptor<HttpRequestLog> captor = ArgumentCaptor.forClass(HttpRequestLog.class);
            verify(requestLogger, timeout(2000)).log(captor.capture());

            HttpRequestLog entry = captor.getValue();
            assertNotSame(request, entry.request());
            assertEquals(request.method(), entry.request().method());
            assertEquals(request.uri(), entry.request().uri());
            assertTrue(entry.request().bodyPublisher().isEmpty());
            assertFalse(entry.body().contains("MY_SUPER_SECRET_KEY"), "API key must not be logged in clear text");
            assertTrue(entry.body().contains("\"***\""), () -> "API key must be masked, but was: " + entry.body());
        }

        @Test
        void should_invoke_custom_response_logger_with_populated_fields_on_success() throws Exception {

            HttpResponseLogger responseLogger = mock(HttpResponseLogger.class);
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .header("Watsonx-AI-SDK-Request-Id", "req-123")
                .GET()
                .build();

            URI responseUri = URI.create("http://localhost/response");
            HttpHeaders headers = HttpHeaders.of(Map.of("Content-Type", List.of("application/json")), (k, v) -> true);
            HttpResponse<String> response = mock(HttpResponse.class);
            when(response.body()).thenReturn("{\"access_token\":\"MY_SUPER_SECRET_TOKEN\"}");
            when(response.statusCode()).thenReturn(200);
            when(response.headers()).thenReturn(headers);
            when(response.uri()).thenReturn(responseUri);

            var interceptor =
                new LoggerInterceptor(LogMode.RESPONSE, null, org.slf4j.event.Level.INFO, responseLogger, org.slf4j.event.Level.INFO);
            intercept(interceptor, request, response);

            ArgumentCaptor<HttpResponseLog> captor = ArgumentCaptor.forClass(HttpResponseLog.class);
            verify(responseLogger, timeout(2000)).log(captor.capture());

            HttpResponseLog entry = captor.getValue();
            assertEquals("req-123", entry.requestId());
            assertEquals(200, entry.statusCode());
            assertEquals(headers, entry.headers());
            assertEquals(responseUri, entry.uri());
            assertFalse(entry.body().contains("MY_SUPER_SECRET_TOKEN"), "Access token must not be logged in clear text");
            assertTrue(entry.body().contains("\"***\""), () -> "Access token must be masked, but was: " + entry.body());
            assertNull(entry.error());
        }

        @Test
        void should_invoke_custom_response_logger_with_masked_body_and_error_on_exception() throws Exception {

            HttpResponseLogger responseLogger = mock(HttpResponseLogger.class);
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .GET()
                .build();

            LoggerInterceptor.Chain chain = mock(LoggerInterceptor.Chain.class);
            BodyHandler<String> bodyHandler = BodyHandlers.ofString();
            WatsonxException exception = new WatsonxException("Invalid apikey=MY_SUPER_SECRET_KEY", 401, null);
            when(chain.proceed(request, bodyHandler)).thenThrow(exception);

            var interceptor =
                new LoggerInterceptor(LogMode.RESPONSE, null, org.slf4j.event.Level.INFO, responseLogger, org.slf4j.event.Level.INFO);
            assertThrows(WatsonxException.class, () -> interceptor.intercept(request, bodyHandler, 0, chain));

            ArgumentCaptor<HttpResponseLog> captor = ArgumentCaptor.forClass(HttpResponseLog.class);
            verify(responseLogger, timeout(2000)).log(captor.capture());

            HttpResponseLog entry = captor.getValue();
            assertEquals(401, entry.statusCode());
            assertNull(entry.headers());
            assertNull(entry.uri());
            assertFalse(entry.body().contains("MY_SUPER_SECRET_KEY"), "API key must not be logged in clear text");
            assertTrue(entry.body().contains("apikey=***"), () -> "API key must be masked, but was: " + entry.body());
            assertNotSame(exception, entry.error());
            assertNull(entry.error().getCause());
            assertEquals(0, entry.error().getSuppressed().length);
            StringWriter trace = new StringWriter();
            entry.error().printStackTrace(new PrintWriter(trace));
            assertFalse(trace.toString().contains("MY_SUPER_SECRET_KEY"));
            assertTrue(exception.getMessage().contains("MY_SUPER_SECRET_KEY"));
        }

        @Test
        void should_fire_custom_logger_at_its_configured_level_even_when_default_info_is_disabled() throws Exception {

            String loggerName = LoggerInterceptor.class.getName();
            Configurator.setLevel(loggerName, Level.WARN);
            try {
                HttpRequestLogger requestLogger = mock(HttpRequestLogger.class);
                HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost"))
                    .GET()
                    .build();

                var interceptor =
                    new LoggerInterceptor(LogMode.REQUEST, requestLogger, org.slf4j.event.Level.WARN, null, org.slf4j.event.Level.INFO);
                intercept(interceptor, request);

                verify(requestLogger, timeout(2000)).log(any());
            } finally {
                Configurator.setLevel(loggerName, Level.INFO);
            }
        }

        @Test
        void should_not_fire_custom_logger_when_its_level_is_more_verbose_than_the_effective_threshold() throws Exception {

            HttpRequestLogger requestLogger = mock(HttpRequestLogger.class);
            AtomicBoolean bodyRead = new AtomicBoolean(false);
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .POST(trackingPublisher("irrelevant", bodyRead))
                .build();

            var interceptor =
                new LoggerInterceptor(LogMode.REQUEST, requestLogger, org.slf4j.event.Level.DEBUG, null, org.slf4j.event.Level.INFO);
            intercept(interceptor, request);

            verify(requestLogger, times(0)).log(any());
            assertFalse(bodyRead.get(), "Request body must not be read when the custom logger's level is disabled");
        }

        @Test
        void should_keep_response_logging_on_default_slf4j_path_when_only_request_logger_is_set() throws Exception {

            HttpRequestLogger requestLogger = mock(HttpRequestLogger.class);
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .GET()
                .build();

            HttpResponse<String> response = mock(HttpResponse.class);
            when(response.body()).thenReturn("body");
            when(response.statusCode()).thenReturn(200);
            when(response.headers()).thenReturn(HttpHeaders.of(Map.of(), (k, v) -> true));
            when(response.uri()).thenReturn(URI.create("http://localhost"));

            var interceptor =
                new LoggerInterceptor(LogMode.BOTH, requestLogger, org.slf4j.event.Level.INFO, null, org.slf4j.event.Level.INFO);

            List<String> logs = captureLogs(() -> intercept(interceptor, request, response));

            verify(requestLogger, timeout(2000)).log(any());
            assertFalse(logs.stream().anyMatch(msg -> msg.startsWith("Request:")), "Request must not use the default SLF4J logging");
            assertTrue(logs.stream().anyMatch(msg -> msg.startsWith("Response:")),
                () -> "Response must still use the default SLF4J logging, but was: " + logs);
        }

        @Test
        void should_keep_request_logging_on_default_slf4j_path_when_only_response_logger_is_set() throws Exception {

            HttpResponseLogger responseLogger = mock(HttpResponseLogger.class);
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(BodyPublishers.ofString("apikey=MY_SUPER_SECRET_KEY"))
                .build();

            HttpResponse<String> response = mock(HttpResponse.class);
            when(response.body()).thenReturn("body");
            when(response.statusCode()).thenReturn(200);
            when(response.headers()).thenReturn(HttpHeaders.of(Map.of(), (k, v) -> true));
            when(response.uri()).thenReturn(URI.create("http://localhost"));

            var interceptor =
                new LoggerInterceptor(LogMode.BOTH, null, org.slf4j.event.Level.INFO, responseLogger, org.slf4j.event.Level.INFO);

            List<String> logs = captureLogs(() -> intercept(interceptor, request, response));

            verify(responseLogger, timeout(2000)).log(any());
            assertTrue(logs.stream().anyMatch(msg -> msg.startsWith("Request:")),
                () -> "Request must still use the default SLF4J logging, but was: " + logs);
            assertFalse(logs.stream().anyMatch(msg -> msg.startsWith("Response:")), "Response must not use the default SLF4J logging");
        }

        @Test
        void should_return_from_sync_intercept_before_custom_request_logger_completes() {

            CountDownLatch loggerEntered = new CountDownLatch(1);
            CountDownLatch loggerBlock = new CountDownLatch(1);
            HttpRequestLogger blockingLogger = entry -> {
                loggerEntered.countDown();
                awaitQuietly(loggerBlock);
            };

            HttpRequest request = HttpRequest.newBuilder().uri(URI.create("http://localhost")).GET().build();
            var interceptor =
                new LoggerInterceptor(LogMode.REQUEST, blockingLogger, org.slf4j.event.Level.INFO, null, org.slf4j.event.Level.INFO);

            assertDoesNotThrow(() -> intercept(interceptor, request));
            assertDoesNotThrow(() -> assertTrue(loggerEntered.await(2, TimeUnit.SECONDS), "custom logger was never invoked"));
            loggerBlock.countDown();
        }

        @Test
        void should_return_from_sync_intercept_before_custom_response_logger_completes() {

            CountDownLatch loggerEntered = new CountDownLatch(1);
            CountDownLatch loggerBlock = new CountDownLatch(1);
            HttpResponseLogger blockingLogger = entry -> {
                loggerEntered.countDown();
                awaitQuietly(loggerBlock);
            };

            HttpRequest request = HttpRequest.newBuilder().uri(URI.create("http://localhost")).GET().build();
            var interceptor =
                new LoggerInterceptor(LogMode.RESPONSE, null, org.slf4j.event.Level.INFO, blockingLogger, org.slf4j.event.Level.INFO);

            assertDoesNotThrow(() -> intercept(interceptor, request));
            assertDoesNotThrow(() -> assertTrue(loggerEntered.await(2, TimeUnit.SECONDS), "custom logger was never invoked"));
            loggerBlock.countDown();
        }

        @Test
        void should_complete_async_intercept_before_custom_response_logger_completes() throws Exception {

            CountDownLatch loggerEntered = new CountDownLatch(1);
            CountDownLatch loggerBlock = new CountDownLatch(1);
            HttpResponseLogger blockingLogger = entry -> {
                loggerEntered.countDown();
                awaitQuietly(loggerBlock);
            };

            HttpRequest request = HttpRequest.newBuilder().uri(URI.create("http://localhost")).GET().build();
            HttpResponse<String> response = mock(HttpResponse.class);
            when(response.body()).thenReturn("body");
            when(response.statusCode()).thenReturn(200);
            when(response.headers()).thenReturn(HttpHeaders.of(Map.of(), (k, v) -> true));
            when(response.uri()).thenReturn(URI.create("http://localhost"));

            LoggerInterceptor.AsyncChain chain = mock(LoggerInterceptor.AsyncChain.class);
            when(chain.proceed(eq(request), eq(BodyHandlers.ofString()))).thenReturn(completedFuture(response));

            var interceptor =
                new LoggerInterceptor(LogMode.RESPONSE, null, org.slf4j.event.Level.INFO, blockingLogger, org.slf4j.event.Level.INFO);

            interceptor.intercept(request, BodyHandlers.ofString(), 0, chain).get(3, TimeUnit.SECONDS);

            assertTrue(loggerEntered.await(2, TimeUnit.SECONDS), "custom logger was never invoked");
            loggerBlock.countDown();
        }

        @Test
        void should_run_custom_loggers_on_callback_executor_not_io_executor() throws Exception {

            CountDownLatch done = new CountDownLatch(2);
            List<String> threadNames = new CopyOnWriteArrayList<>();

            HttpRequestLogger requestLogger = entry -> {
                threadNames.add(Thread.currentThread().getName());
                done.countDown();
            };
            HttpResponseLogger responseLogger = entry -> {
                threadNames.add(Thread.currentThread().getName());
                done.countDown();
            };

            HttpRequest request = HttpRequest.newBuilder().uri(URI.create("http://localhost")).GET().build();
            var interceptor =
                new LoggerInterceptor(LogMode.BOTH, requestLogger, org.slf4j.event.Level.INFO, responseLogger, org.slf4j.event.Level.INFO);

            intercept(interceptor, request);

            assertTrue(done.await(2, TimeUnit.SECONDS), "custom loggers were never invoked");
            threadNames.forEach(name -> assertFalse(name.startsWith("http-io-"), () -> "expected the callback executor, but was: " + name));
        }

        @Test
        void should_not_fail_or_delay_intercept_when_custom_request_logger_throws() throws Exception {

            HttpRequestLogger throwingLogger = entry -> {
                throw new RuntimeException("boom");
            };

            HttpRequest request = HttpRequest.newBuilder().uri(URI.create("http://localhost")).GET().build();
            var interceptor =
                new LoggerInterceptor(LogMode.REQUEST, throwingLogger, org.slf4j.event.Level.INFO, null, org.slf4j.event.Level.INFO);

            CountDownLatch warned = new CountDownLatch(1);
            var log4jLogger = (org.apache.logging.log4j.core.Logger) LogManager.getLogger(LoggerInterceptor.class);
            var appender = new AbstractAppender("test-capture-warn", null, null, true, null) {
                @Override
                public void append(LogEvent event) {
                    if ("Failed to log request".equals(event.getMessage().getFormattedMessage()))
                        warned.countDown();
                }
            };
            appender.start();
            log4jLogger.addAppender(appender);
            try {
                assertDoesNotThrow(() -> intercept(interceptor, request));
                assertTrue(warned.await(2, TimeUnit.SECONDS), "expected a warning to be logged for the failing custom logger");
            } finally {
                log4jLogger.removeAppender(appender);
                appender.stop();
            }
        }

        @Test
        void should_not_fail_or_delay_intercept_when_custom_response_logger_throws() throws Exception {

            HttpResponseLogger throwingLogger = entry -> {
                throw new RuntimeException("boom");
            };

            HttpRequest request = HttpRequest.newBuilder().uri(URI.create("http://localhost")).GET().build();
            var interceptor =
                new LoggerInterceptor(LogMode.RESPONSE, null, org.slf4j.event.Level.INFO, throwingLogger, org.slf4j.event.Level.INFO);

            CountDownLatch warned = new CountDownLatch(1);
            var log4jLogger = (org.apache.logging.log4j.core.Logger) LogManager.getLogger(LoggerInterceptor.class);
            var appender = new AbstractAppender("test-capture-warn", null, null, true, null) {
                @Override
                public void append(LogEvent event) {
                    if ("Failed to log response".equals(event.getMessage().getFormattedMessage()))
                        warned.countDown();
                }
            };
            appender.start();
            log4jLogger.addAppender(appender);
            try {
                assertDoesNotThrow(() -> intercept(interceptor, request));
                assertTrue(warned.await(2, TimeUnit.SECONDS), "expected a warning to be logged for the failing custom logger");
            } finally {
                log4jLogger.removeAppender(appender);
                appender.stop();
            }
        }

        @Test
        void should_warn_without_failing_intercept_when_custom_response_logger_throws_on_error_path() throws Exception {

            HttpResponseLogger throwingLogger = entry -> {
                throw new RuntimeException("boom");
            };

            HttpRequest request = HttpRequest.newBuilder().uri(URI.create("http://localhost")).GET().build();
            LoggerInterceptor.Chain chain = mock(LoggerInterceptor.Chain.class);
            BodyHandler<String> bodyHandler = BodyHandlers.ofString();
            WatsonxException exception = new WatsonxException("error", 500, null);
            when(chain.proceed(request, bodyHandler)).thenThrow(exception);

            var interceptor =
                new LoggerInterceptor(LogMode.RESPONSE, null, org.slf4j.event.Level.INFO, throwingLogger, org.slf4j.event.Level.INFO);

            CountDownLatch warned = new CountDownLatch(1);
            var log4jLogger = (org.apache.logging.log4j.core.Logger) LogManager.getLogger(LoggerInterceptor.class);
            var appender = new AbstractAppender("test-capture-warn", null, null, true, null) {
                @Override
                public void append(LogEvent event) {
                    if ("Failed to log response".equals(event.getMessage().getFormattedMessage()))
                        warned.countDown();
                }
            };
            appender.start();
            log4jLogger.addAppender(appender);
            try {
                assertThrows(WatsonxException.class, () -> interceptor.intercept(request, bodyHandler, 0, chain));
                assertTrue(warned.await(2, TimeUnit.SECONDS), "expected a warning to be logged for the failing custom logger");
            } finally {
                log4jLogger.removeAppender(appender);
                appender.stop();
            }
        }

        @Test
        void should_not_invoke_custom_response_logger_when_reading_the_response_body_throws() {

            HttpResponseLogger responseLogger = mock(HttpResponseLogger.class);
            HttpRequest request = HttpRequest.newBuilder().uri(URI.create("http://localhost")).GET().build();

            HttpResponse<String> response = mock(HttpResponse.class);
            when(response.body()).thenThrow(new RuntimeException("boom"));

            var interceptor =
                new LoggerInterceptor(LogMode.RESPONSE, null, org.slf4j.event.Level.INFO, responseLogger, org.slf4j.event.Level.INFO);

            List<String> logs = captureLogs(() -> intercept(interceptor, request, response));

            findLog(logs, "Failed to log response");
            verify(responseLogger, times(0)).log(any());
        }

        private static void awaitQuietly(CountDownLatch latch) {
            try {
                latch.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        private HttpResponse<String> intercept(LoggerInterceptor interceptor, HttpRequest request) {
            HttpResponse<String> response = mock(HttpResponse.class);
            return intercept(interceptor, request, response);
        }

        private HttpResponse<String> intercept(LoggerInterceptor interceptor, HttpRequest request, HttpResponse<String> response) {
            try {
                LoggerInterceptor.Chain chain = mock(LoggerInterceptor.Chain.class);
                BodyHandler<String> bodyHandler = BodyHandlers.ofString();
                when(chain.proceed(request, bodyHandler)).thenReturn(response);
                return interceptor.intercept(request, bodyHandler, 0, chain);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
    }

    @Test
    void should_mask_default_error_logs_without_changing_the_callers_error() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("https://example.com")).GET().build();
        var failure = new WatsonxException("{\"access_token\":\"SYNTHETIC_HTTP_ERROR_TOKEN\"}", 401, null);
        LoggerInterceptor.Chain chain = mock(LoggerInterceptor.Chain.class);
        when(chain.proceed(request, BodyHandlers.ofString())).thenThrow(failure);
        List<String> logs = captureLogs(() -> {
            var thrown = assertThrows(WatsonxException.class,
                () -> new LoggerInterceptor(LogMode.RESPONSE).intercept(request, BodyHandlers.ofString(), 0, chain));
            assertSame(failure, thrown);
        });
        assertFalse(findLog(logs, "Response:").contains("SYNTHETIC_HTTP_ERROR_TOKEN"));
        assertTrue(failure.getMessage().contains("SYNTHETIC_HTTP_ERROR_TOKEN"));
    }

    @Test
    void should_mask_secrets_inside_quoted_error_messages_for_default_and_custom_loggers() throws Exception {
        for (boolean custom : List.of(false, true)) {
            for (String message : List.of("Don't forget: password=SYNTHETIC_QUOTED_SECRET",
                "Server said 'password=SYNTHETIC_QUOTED_SECRET' while rejecting input",
                "Error \"authorization=SYNTHETIC_QUOTED_SECRET\" while rejecting input")) {
                HttpRequest request = HttpRequest.newBuilder(URI.create("https://example.com")).GET().build();
                var failure = new WatsonxException(message, 401, null);
                var handler = BodyHandlers.ofString();
                LoggerInterceptor.Chain chain = mock(LoggerInterceptor.Chain.class);
                when(chain.proceed(request, handler)).thenThrow(failure);
                HttpResponseLogger responseLogger = custom ? mock(HttpResponseLogger.class) : null;
                var interceptor = new LoggerInterceptor(LogMode.RESPONSE, null, INFO, responseLogger, INFO);

                List<String> logs = captureLogs(() -> assertSame(failure,
                    assertThrows(WatsonxException.class, () -> interceptor.intercept(request, handler, 0, chain))));

                if (custom) {
                    ArgumentCaptor<HttpResponseLog> captor = ArgumentCaptor.forClass(HttpResponseLog.class);
                    verify(responseLogger, timeout(2000)).log(captor.capture());
                    HttpResponseLog entry = captor.getValue();
                    var trace = new StringWriter();
                    entry.error().printStackTrace(new PrintWriter(trace));
                    assertFalse((entry.body() + trace).contains("SYNTHETIC_QUOTED_SECRET"));
                    assertTrue(entry.body().contains("***"));
                } else {
                    String diagnostic = findLog(logs, "Response:");
                    assertFalse(diagnostic.contains("SYNTHETIC_QUOTED_SECRET"));
                    assertTrue(diagnostic.contains("***"));
                }
                assertEquals(message, failure.getMessage());
            }
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void should_not_subscribe_to_arbitrary_publishers_for_logging() throws Exception {
        AtomicBoolean subscribed = new AtomicBoolean();
        HttpRequest request = HttpRequest.newBuilder(URI.create("https://example.com"))
            .POST(trackingPublisher("password=SYNTHETIC_PUBLISHER_SECRET", subscribed)).build();
        HttpRequestLogger requestLogger = mock(HttpRequestLogger.class);
        var interceptor = new LoggerInterceptor(LogMode.REQUEST, requestLogger, INFO, null, null);
        LoggerInterceptor.Chain chain = mock(LoggerInterceptor.Chain.class);
        when(chain.proceed(request, BodyHandlers.ofString())).thenReturn(mock(HttpResponse.class));
        interceptor.intercept(request, BodyHandlers.ofString(), 0, chain);
        ArgumentCaptor<HttpRequestLog> captor = ArgumentCaptor.forClass(HttpRequestLog.class);
        verify(requestLogger, timeout(2000)).log(captor.capture());
        assertFalse(subscribed.get());
        assertTrue(captor.getValue().request().bodyPublisher().isEmpty());
        assertFalse(captor.getValue().body().contains("SYNTHETIC_PUBLISHER_SECRET"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void should_leave_response_line_streams_unconsumed_with_default_and_custom_loggers() throws Exception {
        for (boolean custom : List.of(false, true)) {
            HttpRequest request = HttpRequest.newBuilder(URI.create("https://example.com")).GET().build();
            HttpResponse<Stream<String>> response = mock(HttpResponse.class);
            Stream<String> lines = Stream.of("first", "second");
            when(response.body()).thenReturn(lines);
            when(response.statusCode()).thenReturn(200);
            HttpResponseLogger responseLogger = custom ? mock(HttpResponseLogger.class) : null;
            var interceptor = new LoggerInterceptor(LogMode.RESPONSE, null, null, responseLogger, INFO);
            LoggerInterceptor.Chain chain = mock(LoggerInterceptor.Chain.class);
            when(chain.proceed(request, BodyHandlers.ofLines())).thenReturn(response);
            assertSame(response, interceptor.intercept(request, BodyHandlers.ofLines(), 0, chain));
            assertEquals(List.of("first", "second"), lines.toList());
            if (custom) {
                ArgumentCaptor<HttpResponseLog> captor = ArgumentCaptor.forClass(HttpResponseLog.class);
                verify(responseLogger, timeout(2000)).log(captor.capture());
                assertNull(captor.getValue().body());
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void should_log_checked_connection_errors_without_changing_the_exception(boolean custom) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost")).GET().build();
        var failure = new ConnectException("password=synthetic-connection-secret");
        LoggerInterceptor.Chain chain = mock(LoggerInterceptor.Chain.class);
        when(chain.proceed(request, BodyHandlers.ofString())).thenThrow(failure);
        HttpResponseLogger responseLogger = custom ? mock(HttpResponseLogger.class) : null;
        var interceptor = new LoggerInterceptor(LogMode.RESPONSE, null, INFO, responseLogger, INFO);
        List<String> logs = captureLogs(() -> assertSame(failure,
            assertThrows(ConnectException.class, () -> interceptor.intercept(request, BodyHandlers.ofString(), 0, chain))));
        if (custom) {
            ArgumentCaptor<HttpResponseLog> captor = ArgumentCaptor.forClass(HttpResponseLog.class);
            verify(responseLogger, timeout(2000)).log(captor.capture());
            HttpResponseLog entry = captor.getValue();
            assertEquals(-1, entry.statusCode());
            assertFalse(entry.body().contains("synthetic-connection-secret"));
            assertEquals(List.of(failure.getStackTrace()), List.of(entry.error().getStackTrace()));
            assertNull(entry.error().getCause());
        } else {
            assertFalse(findLog(logs, "Response:").contains("synthetic-connection-secret"));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    @SuppressWarnings("unchecked")
    void should_continue_the_call_when_request_diagnostics_fail(boolean async) throws Exception {
        HttpRequest request = mock(HttpRequest.class);
        when(request.headers()).thenReturn(HttpHeaders.of(Map.of(), (name, value) -> true));
        when(request.bodyPublisher()).thenThrow(new StackOverflowError());
        var response = (HttpResponse<String>) mock(HttpResponse.class);
        var interceptor = new LoggerInterceptor(LogMode.REQUEST);
        if (async) {
            LoggerInterceptor.AsyncChain chain = mock(LoggerInterceptor.AsyncChain.class);
            when(chain.proceed(request, BodyHandlers.ofString())).thenReturn(completedFuture(response));
            assertSame(response, interceptor.intercept(request, BodyHandlers.ofString(), 0, chain).get(3, TimeUnit.SECONDS));
        } else {
            LoggerInterceptor.Chain chain = mock(LoggerInterceptor.Chain.class);
            when(chain.proceed(request, BodyHandlers.ofString())).thenReturn(response);
            assertSame(response, interceptor.intercept(request, BodyHandlers.ofString(), 0, chain));
        }
    }

    private static List<String> captureLogs(Runnable action) {
        var logger = (org.apache.logging.log4j.core.Logger) LogManager.getLogger(LoggerInterceptor.class);
        List<String> messages = new CopyOnWriteArrayList<>();
        var appender = new AbstractAppender("test-capture", null, null, true, null) {
            @Override
            public void append(LogEvent event) {
                messages.add(event.getMessage().getFormattedMessage());
            }
        };
        appender.start();
        logger.addAppender(appender);
        try {
            action.run();
        } finally {
            logger.removeAppender(appender);
            appender.stop();
        }
        return messages;
    }

    private static String findLog(List<String> logs, String prefix) {
        return logs.stream()
            .filter(msg -> msg.startsWith(prefix))
            .findFirst()
            .orElseThrow(() -> new AssertionError("No log found starting with '" + prefix + "' in: " + logs));
    }

    private static BodyPublisher trackingPublisher(String body, AtomicBoolean subscribed) {
        BodyPublisher delegate = BodyPublishers.ofString(body);
        return new BodyPublisher() {
            @Override
            public long contentLength() {
                return delegate.contentLength();
            }

            @Override
            public void subscribe(Flow.Subscriber<? super ByteBuffer> subscriber) {
                subscribed.set(true);
                delegate.subscribe(subscriber);
            }
        };
    }
}
