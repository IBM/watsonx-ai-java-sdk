/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.chat;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlMatching;
import static com.ibm.watsonx.ai.core.Json.prettyPrint;
import static com.ibm.watsonx.ai.core.Json.toJson;
import static com.ibm.watsonx.ai.utils.HttpUtils.bodyPublisherToString;
import static com.ibm.watsonx.ai.utils.Utils.isVirtual;
import static java.util.Objects.nonNull;
import static java.util.concurrent.CompletableFuture.completedFuture;
import static java.util.concurrent.CompletableFuture.failedFuture;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import java.net.URI;
import java.net.http.HttpResponse.BodyHandler;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.junit.jupiter.api.condition.DisabledInNativeImage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledForJreRange;
import org.junit.jupiter.api.condition.JRE;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.skyscreamer.jsonassert.JSONAssert;
import com.ibm.watsonx.ai.core.exception.JsonException;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.ibm.watsonx.ai.AbstractWatsonxTest;
import com.ibm.watsonx.ai.CloudRegion;
import com.ibm.watsonx.ai.chat.exception.EmptyChatResponseException;
import com.ibm.watsonx.ai.chat.exception.ModerationException;
import com.ibm.watsonx.ai.chat.interceptor.ToolInterceptor;
import com.ibm.watsonx.ai.chat.model.AssistantMessage;
import com.ibm.watsonx.ai.chat.model.BaseChatParameters.ToolChoiceOption;
import com.ibm.watsonx.ai.chat.model.ChatMessage;
import com.ibm.watsonx.ai.chat.model.ChatParameters;
import com.ibm.watsonx.ai.chat.model.CompletedToolCall;
import com.ibm.watsonx.ai.chat.model.ControlMessage;
import com.ibm.watsonx.ai.chat.model.ExtractionTags;
import com.ibm.watsonx.ai.chat.model.ExtractionTags.Response;
import com.ibm.watsonx.ai.chat.model.ExtractionTags.Think;
import com.ibm.watsonx.ai.chat.model.FinishReason;
import com.ibm.watsonx.ai.chat.model.FunctionCall;
import com.ibm.watsonx.ai.chat.model.Image;
import com.ibm.watsonx.ai.chat.model.Image.Detail;
import com.ibm.watsonx.ai.chat.model.ImageContent;
import com.ibm.watsonx.ai.chat.model.PartialChatResponse;
import com.ibm.watsonx.ai.chat.model.PartialToolCall;
import com.ibm.watsonx.ai.chat.model.SystemMessage;
import com.ibm.watsonx.ai.chat.model.Thinking;
import com.ibm.watsonx.ai.chat.model.Tool;
import com.ibm.watsonx.ai.chat.model.ToolArguments;
import com.ibm.watsonx.ai.chat.model.ToolCall;
import com.ibm.watsonx.ai.chat.model.ToolMessage;
import com.ibm.watsonx.ai.chat.model.UserMessage;
import com.ibm.watsonx.ai.chat.model.schema.JsonSchema;
import com.ibm.watsonx.ai.core.Json;
import com.ibm.watsonx.ai.core.exception.AuthenticationTokenExpiredException;
import com.ibm.watsonx.ai.core.exception.WatsonxException;
import com.ibm.watsonx.ai.core.exception.model.WatsonxError;

@ExtendWith(MockitoExtension.class)
@Isolated("Verifies executor/thread behavior with tight timeouts; must run without concurrent CPU contention.")
@DisabledInNativeImage
public class ChatServiceStreamingTest extends AbstractWatsonxTest {

    /**
     * A minimal stream whose assistant message is split so that the words "Hello world" span three tokens.
     */
    private static final String SPLIT_WORD_STREAMING_RESPONSE =
        """
            id: 1
            event: message
            data: {"id":"chatcmpl-1","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":"Hello"}}],"created":1764692529}

            id: 2
            event: message
            data: {"id":"chatcmpl-1","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"content":" wor"}}],"created":1764692529}

            id: 3
            event: message
            data: {"id":"chatcmpl-1","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"content":"ld!"}}],"created":1764692529}

            id: 4
            event: message
            data: {"id":"chatcmpl-1","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":"stop","delta":{"content":""}}],"created":1764692529}

            id: 5
            event: message
            data: {"id":"chatcmpl-1","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[],"created":1764692529,"usage":{"completion_tokens":3,"prompt_tokens":10,"total_tokens":13}}
            """;

    @Test
    void should_fail_stream_with_watsonx_exception_when_sse_error_contains_details() {
        var callbackError = new AtomicReference<Throwable>();
        var errorCalls = new AtomicInteger();
        var completionCalls = new AtomicInteger();
        var response = structuredSseErrorService().chatStreaming("Hi", new ChatHandler() {
            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {}

            @Override
            public void onError(Throwable error) {
                errorCalls.incrementAndGet();
                callbackError.set(error);
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                completionCalls.incrementAndGet();
            }

            @Override
            public boolean failOnFirstError() {
                return true;
            }
        });

        try {
            var failure = assertThrows(ExecutionException.class, () -> response.get(5, TimeUnit.SECONDS));
            assertStructuredSseError(failure.getCause());
            assertSame(failure.getCause(), callbackError.get());
            assertEquals(1, errorCalls.get());
            assertEquals(0, completionCalls.get());
        } finally {
            response.cancel(true);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void should_fail_consumer_stream_when_sse_error_contains_details(boolean withThinkingConsumer) {
        var service = structuredSseErrorService();
        var partial = new StringBuilder();
        var response = withThinkingConsumer
            ? service.chatStreaming("Hi", partial::append, ignored -> {})
            : service.chatStreaming("Hi", partial::append);

        try {
            var failure = assertThrows(ExecutionException.class, () -> response.get(5, TimeUnit.SECONDS));
            assertStructuredSseError(failure.getCause());
            assertEquals("Partial answer", partial.toString());
        } finally {
            response.cancel(true);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void should_fail_stream_when_a_consumer_throws(boolean thinkingConsumer) {
        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("token"));
        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withHeader("Content-Type", "text/event-stream")
                .withBody("""
                    data: {"choices":[{"index":0,"delta":{"role":"assistant","reasoning_content":"Thinking"}}]}

                    data: {"choices":[{"index":0,"delta":{"content":"Answer"},"finish_reason":"stop"}]}

                    """)));
        var service = defaultRequestServiceBuilder().baseUrl(wireMock.getRuntimeInfo().getHttpBaseUrl()).build();
        var failure = new IllegalStateException("consumer failed");
        var answer = new StringBuilder();
        Consumer<String> failingConsumer = ignored -> {
            throw failure;
        };
        var response = thinkingConsumer
            ? service.chatStreaming("Hi", answer::append, failingConsumer)
            : service.chatStreaming("Hi", failingConsumer);

        assertSame(failure, assertThrows(ExecutionException.class, () -> response.get(5, TimeUnit.SECONDS)).getCause());
        assertTrue(answer.isEmpty());
    }

    @Test
    void should_preserve_partial_response_after_structured_sse_error_by_default() {
        var callbackError = new AtomicReference<Throwable>();
        var completeResponse = new AtomicReference<ChatResponse>();
        var errorCalls = new AtomicInteger();
        var partial = new StringBuilder();
        var response = structuredSseErrorService().chatStreaming("Hi", new ChatHandler() {
            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {
                partial.append(partialResponse);
            }

            @Override
            public void onError(Throwable error) {
                errorCalls.incrementAndGet();
                callbackError.set(error);
            }

            @Override
            public void onCompleteResponse(ChatResponse completed) {
                completeResponse.set(completed);
            }
        });

        try {
            var completed = assertDoesNotThrow(() -> response.get(5, TimeUnit.SECONDS));
            assertStructuredSseError(callbackError.get());
            assertEquals(1, errorCalls.get());
            assertSame(completed, completeResponse.get());
            assertEquals("Partial answer", partial.toString());
            assertEquals("Partial answer", completed.toAssistantMessage().content());
            assertEquals(FinishReason.ERROR, completed.finishReason());
        } finally {
            response.cancel(true);
        }
    }

    @Test
    void should_stream_chat_response_in_chunks_correctly() throws Exception {

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withHeader(TRANSACTION_ID_HEADER, equalTo("my-transaction-id"))
            .withRequestBody(equalToJson("""
                {
                    "model_id": "meta-llama/llama-4-maverick-17b-128e-instruct-fp8",
                    "model": "meta-llama/llama-4-maverick-17b-128e-instruct-fp8",
                    "project_id": "63dc4cf1-252f-424b-b52d-5cdd9814987f",
                    "messages": [
                        {
                            "role": "system",
                            "content": "You are an expert translator and you give the translation of single words"
                        },
                        {
                            "role": "user",
                            "content": [
                                {
                                    "type": "text",
                                    "text": "Translate \\"Hello\\" in Italian"
                                }
                            ]
                        }
                    ],
                    "max_completion_tokens": 0,
                    "temperature": 0
                }"""))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(5, 200)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"chatcmpl-5d8c131decbb6978cba5df10267aa3ff","object":"chat.completion.chunk","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8", "model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":""}}],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.541Z","system":{"warnings":[{"message":"This model is a Non-IBM Product governed by a third-party license that may impose use restrictions and other obligations. By using this model you agree to its terms as identified in the following URL.","id":"disclaimer_warning","more_info":"https://dataplatform.cloud.ibm.com/docs/content/wsj/analyze-data/fm-models.html?context=wx"}]}}

                        id: 2
                        event: message
                        data: {"id":"chatcmpl-5d8c131decbb6978cba5df10267aa3ff","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"content":"C"}}],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.542Z"}

                        id: 3
                        event: message
                        data: {"id":"chatcmpl-5d8c131decbb6978cba5df10267aa3ff","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"content":"iao"}}],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.552Z"}

                        id: 4
                        event: message
                        data: {"id":"chatcmpl-5d8c131decbb6978cba5df10267aa3ff","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":"stop","delta":{"content":""}}],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.563Z"}

                        id: 5
                        event: message
                        data: {"id":"chatcmpl-5d8c131decbb6978cba5df10267aa3ff","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.564Z","usage":{"completion_tokens":3,"prompt_tokens":38,"total_tokens":41}}
                        """)));


        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("meta-llama/llama-4-maverick-17b-128e-instruct-fp8")
            .projectId("63dc4cf1-252f-424b-b52d-5cdd9814987f")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .version(API_VERSION)
            .build();

        var messages = List.<ChatMessage>of(
            SystemMessage.of("You are an expert translator and you give the translation of single words"),
            UserMessage.text("Translate \"Hello\" in Italian")
        );

        var chatParameters = ChatParameters.builder()
            .maxCompletionTokens(0)
            .temperature(0.0)
            .transactionId("my-transaction-id")
            .build();

        CompletableFuture<ChatResponse> result = new CompletableFuture<>();
        chatService.chatStreaming(messages, chatParameters, new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {
                assertNotNull(partialChatResponse.choices());
                assertEquals(1, partialChatResponse.choices().size());
                var chunk = partialChatResponse.choices().get(0).delta().content();
                assertTrue(chunk.equals(partialResponse));
                assertTrue(chunk.equals("C") || chunk.equals("iao"));
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                result.complete((TextChatResponse) completeResponse);
            }

            @Override
            public void onError(Throwable error) {
                result.completeExceptionally(error);
            }

            @Override
            public void onPartialToolCall(PartialToolCall partialToolCall) {
                fail("Unexpected partial tool call");
            }

            @Override
            public void onCompleteToolCall(CompletedToolCall completeToolCall) {
                fail("Unexpected complete tool call");
            }
        });

        TextChatResponse response = (TextChatResponse) assertDoesNotThrow(() -> result.get(3, TimeUnit.SECONDS));
        assertNotNull(response);
        assertNotNull(response.choices());
        assertEquals(1, response.choices().size());
        assertEquals("stop", response.choices().get(0).finishReason());
        assertEquals(0, response.choices().get(0).index());
        assertEquals("Ciao", response.choices().get(0).message().content());
        assertEquals("Ciao", response.toAssistantMessage().content());
        assertNotNull(response.created());
        assertNotNull(response.createdAt());
        assertNotNull(response.id());
        assertNotNull(response.model());
        assertNotNull(response.modelId());
        assertNotNull(response.modelVersion());
        assertNotNull(response.object());
        assertNotNull(response.usage());
        assertNotNull(response.usage().completionTokens());
        assertNotNull(response.usage().promptTokens());
        assertNotNull(response.usage().totalTokens());
    }


    @Test
    void should_stream_tool_calls_and_capture_partial_and_complete_tool_responses() throws Exception {

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withRequestBody(equalToJson("""
                {
                  "model_id" : "ibm/granite-3-3-8b-instruct",
                  "model": "ibm/granite-3-3-8b-instruct",
                  "project_id" : "63dc4cf1-252f-424b-b52d-5cdd9814987f",
                  "messages" : [ {
                    "role" : "user",
                    "content" : [ {
                      "type" : "text",
                      "text" : "Tell me the result of (2 + 2) - 2"
                    } ]
                  } ],
                  "tools" : [ {
                    "type" : "function",
                    "function" : {
                      "name" : "sum",
                      "description" : "execute the sum of two number",
                      "parameters" : {
                        "type" : "object",
                        "properties" : {
                          "firstNumber" : {
                            "type" : "integer"
                          },
                          "secondNumber" : {
                            "type" : "integer"
                          }
                        }
                      }
                    }
                  }, {
                    "type" : "function",
                    "function" : {
                      "name" : "subtraction",
                      "description" : "execute the subtraction of two number",
                      "parameters" : {
                        "type" : "object",
                        "properties" : {
                          "firstNumber" : {
                            "type" : "integer"
                          },
                          "secondNumber" : {
                            "type" : "integer"
                          }
                        }
                      }
                    }
                  } ]
                }"""))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(7, 200)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"chatcmpl-cc34b5ea3120fa9e07b18c5125d66602","object":"chat.completion.chunk","model_id":"ibm/granite-3-3-8b-instruct","model":"ibm/granite-3-3-8b-instruct","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":""}}],"created":1749764735,"model_version":"3.3.0","created_at":"2025-06-12T21:45:35.150Z","system":{"warnings":[{"message":"The value of 'max_completion_tokens' for this model was set to value 1024","id":"unspecified_max_completion_tokens","additional_properties":{"limit":0,"new_value":1024,"parameter":"max_completion_tokens","value":0}}]}}

                        id: 2
                        event: message
                        data: {"id":"chatcmpl-cc34b5ea3120fa9e07b18c5125d66602","object":"chat.completion.chunk","model_id":"ibm/granite-3-3-8b-instruct","model":"ibm/granite-3-3-8b-instruct","choices":[{"index":0,"finish_reason":null,"delta":{"content":""}}],"created":1749764735,"model_version":"3.3.0","created_at":"2025-06-12T21:45:35.151Z"}

                        id: 3
                        event: message
                        data: {"id":"chatcmpl-cc34b5ea3120fa9e07b18c5125d66602","object":"chat.completion.chunk","model_id":"ibm/granite-3-3-8b-instruct","model":"ibm/granite-3-3-8b-instruct","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"id":"chatcmpl-tool-af37032523934f019aa7258469580a7a","type":"function","function":{"name":"sum","arguments":""}}]}}],"created":1749764735,"model_version":"3.3.0","created_at":"2025-06-12T21:45:35.348Z"}

                        id: 4
                        event: message
                        data: {"id":"chatcmpl-cc34b5ea3120fa9e07b18c5125d66602","object":"chat.completion.chunk","model_id":"ibm/granite-3-3-8b-instruct","model":"ibm/granite-3-3-8b-instruct","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"{\\"firstNumber\\": 2, \\"secondNumber\\": 2}"}}]}}],"created":1749764735,"model_version":"3.3.0","created_at":"2025-06-12T21:45:35.357Z"}

                        id: 5
                        event: message
                        data: {"id":"chatcmpl-cc34b5ea3120fa9e07b18c5125d66602","object":"chat.completion.chunk","model_id":"ibm/granite-3-3-8b-instruct","model":"ibm/granite-3-3-8b-instruct","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":1,"id":"chatcmpl-tool-f762db03c60f441dba57bab09552bb7b","type":"function","function":{"name":"subtraction","arguments":""}}]}}],"created":1749764735,"model_version":"3.3.0","created_at":"2025-06-12T21:45:35.555Z"}

                        id: 6
                        event: message
                        data: {"id":"chatcmpl-cc34b5ea3120fa9e07b18c5125d66602","object":"chat.completion.chunk","model_id":"ibm/granite-3-3-8b-instruct","model":"ibm/granite-3-3-8b-instruct","choices":[{"index":0,"finish_reason":"tool_calls","delta":{"tool_calls":[{"index":1,"function":{"name":"","arguments":"{\\"firstNumber\\": 2, \\"secondNumber\\": 2}"}}]}}],"created":1749764735,"model_version":"3.3.0","created_at":"2025-06-12T21:45:35.564Z"}

                        id: 7
                        event: message
                        data: {"id":"chatcmpl-cc34b5ea3120fa9e07b18c5125d66602","object":"chat.completion.chunk","model_id":"ibm/granite-3-3-8b-instruct","model":"ibm/granite-3-3-8b-instruct","choices":[],"created":1749764735,"model_version":"3.3.0","created_at":"2025-06-12T21:45:35.565Z","usage":{"completion_tokens":49,"prompt_tokens":319,"total_tokens":368}}
                        """)));


        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("ibm/granite-3-3-8b-instruct")
            .projectId("63dc4cf1-252f-424b-b52d-5cdd9814987f")
            .logResponses(true)
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .build();


        var messages = List.<ChatMessage>of(
            UserMessage.text("Tell me the result of (2 + 2) - 2")
        );

        var tools = List.of(
            Tool.of(
                "sum",
                "execute the sum of two number",
                JsonSchema.object()
                    .property("firstNumber", JsonSchema.integer())
                    .property("secondNumber", JsonSchema.integer())
            ),
            Tool.of(
                "subtraction",
                "execute the subtraction of two number",
                JsonSchema.object()
                    .property("firstNumber", JsonSchema.integer())
                    .property("secondNumber", JsonSchema.integer())
            )
        );

        List<PartialToolCall> toolFetchers = new ArrayList<>();
        List<CompletedToolCall> toolCalls = new ArrayList<>();

        CompletableFuture<ChatResponse> result = new CompletableFuture<>();
        chatService.chatStreaming(messages, tools, new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {}

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                result.complete((TextChatResponse) completeResponse);
            }

            @Override
            public void onError(Throwable error) {
                result.completeExceptionally(error);
            }

            @Override
            public void onPartialToolCall(PartialToolCall partialToolCall) {
                toolFetchers.add(partialToolCall);
            }

            @Override
            public void onCompleteToolCall(CompletedToolCall completeToolCall) {
                toolCalls.add(completeToolCall);
            }
        });

        TextChatResponse response = (TextChatResponse) assertDoesNotThrow(() -> result.get(3, TimeUnit.SECONDS));
        assertNotNull(response);
        assertEquals(1749764735, response.created());
        assertEquals("2025-06-12T21:45:35.150Z", response.createdAt());
        assertEquals("chatcmpl-cc34b5ea3120fa9e07b18c5125d66602", response.id());
        assertEquals("ibm/granite-3-3-8b-instruct", response.model());
        assertEquals("ibm/granite-3-3-8b-instruct", response.modelId());
        assertEquals("3.3.0", response.modelVersion());
        assertEquals("chat.completion.chunk", response.object());
        assertNotNull(response.usage());
        assertEquals(49, response.usage().completionTokens());
        assertEquals(319, response.usage().promptTokens());
        assertEquals(368, response.usage().totalTokens());
        assertNotNull(response.choices());
        assertEquals(1, response.choices().size());
        assertEquals(0, response.choices().get(0).index());
        assertEquals("tool_calls", response.choices().get(0).finishReason());
        assertNotNull(response.choices().get(0).message());
        assertNull(response.choices().get(0).message().content());
        assertNull(response.choices().get(0).message().refusal());
        assertEquals("assistant", response.choices().get(0).message().role());
        assertEquals(2, response.choices().get(0).message().toolCalls().size());
        assertEquals("chatcmpl-tool-af37032523934f019aa7258469580a7a",
            response.choices().get(0).message().toolCalls().get(0).id());
        assertEquals(0, response.choices().get(0).message().toolCalls().get(0).index());
        assertEquals("function", response.choices().get(0).message().toolCalls().get(0).type());
        assertEquals("sum", response.choices().get(0).message().toolCalls().get(0).function().name());
        assertEquals("{\"firstNumber\": 2, \"secondNumber\": 2}",
            response.choices().get(0).message().toolCalls().get(0).function().arguments());
        assertEquals("chatcmpl-tool-f762db03c60f441dba57bab09552bb7b",
            response.choices().get(0).message().toolCalls().get(1).id());
        assertEquals(1, response.choices().get(0).message().toolCalls().get(1).index());
        assertEquals("function", response.choices().get(0).message().toolCalls().get(1).type());
        assertEquals("subtraction", response.choices().get(0).message().toolCalls().get(1).function().name());
        assertEquals("{\"firstNumber\": 2, \"secondNumber\": 2}",
            response.choices().get(0).message().toolCalls().get(1).function().arguments());


        assertEquals(2, toolFetchers.size());
        assertEquals(
            "{\"completion_id\":\"chatcmpl-cc34b5ea3120fa9e07b18c5125d66602\",\"index\":0,\"tool_index\":0,\"id\":\"chatcmpl-tool-af37032523934f019aa7258469580a7a\",\"name\":\"sum\",\"arguments\":\"{\\\"firstNumber\\\": 2, \\\"secondNumber\\\": 2}\"}",
            toJson(toolFetchers.get(0)));
        assertEquals(
            "{\"completion_id\":\"chatcmpl-cc34b5ea3120fa9e07b18c5125d66602\",\"index\":0,\"tool_index\":1,\"id\":\"chatcmpl-tool-f762db03c60f441dba57bab09552bb7b\",\"name\":\"subtraction\",\"arguments\":\"{\\\"firstNumber\\\": 2, \\\"secondNumber\\\": 2}\"}",
            toJson(toolFetchers.get(1)));

        assertEquals(2, toolCalls.size());

        assertEquals("chatcmpl-cc34b5ea3120fa9e07b18c5125d66602", toolCalls.get(0).completionId());
        assertEquals(new ToolCall(
            0,
            "chatcmpl-tool-af37032523934f019aa7258469580a7a",
            "function",
            new FunctionCall("sum", "{\"firstNumber\": 2, \"secondNumber\": 2}")
        ), toolCalls.get(0).toolCall());

        assertEquals("chatcmpl-cc34b5ea3120fa9e07b18c5125d66602", toolCalls.get(1).completionId());
        assertEquals(new ToolCall(
            1,
            "chatcmpl-tool-f762db03c60f441dba57bab09552bb7b",
            "function",
            new FunctionCall("subtraction", "{\"firstNumber\": 2, \"secondNumber\": 2}")
        ), toolCalls.get(1).toolCall());
    }

    @Test
    void should_stream_chat_response_and_handle_required_tool_choice_correctly() throws Exception {


        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withHeader(TRANSACTION_ID_HEADER, equalTo("my-transaction-id"))
            .withRequestBody(equalToJson("""
                  {
                    "model_id": "meta-llama/llama-4-maverick-17b-128e-instruct-fp8",
                    "model": "meta-llama/llama-4-maverick-17b-128e-instruct-fp8",
                    "project_id": "63dc4cf1-252f-424b-b52d-5cdd9814987f",
                    "messages": [
                        {
                            "role": "user",
                            "content": [
                                {
                                    "type": "text",
                                    "text": "Tell me the result of (2 + 2) - 2"
                                }
                            ]
                        }
                    ],
                    "tools": [
                        {
                            "type": "function",
                            "function": {
                                "name": "sum",
                                "description": "execute the sum of two number",
                                "parameters": {
                                    "type": "object",
                                    "properties": {
                                        "firstNumber": {
                                            "type": "integer"
                                        },
                                        "secondNumber": {
                                            "type": "integer"
                                        }
                                    }
                                }
                            }
                        },
                        {
                            "type": "function",
                            "function": {
                                "name": "subtraction",
                                "description": "execute the subtraction of two number",
                                "parameters": {
                                    "type": "object",
                                    "properties": {
                                        "firstNumber": {
                                            "type": "integer"
                                        },
                                        "secondNumber": {
                                            "type": "integer"
                                        }
                                    }
                                }
                            }
                        }
                    ],
                    "tool_choice_option": "required"
                }"""))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(30, 200)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":""}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.126Z","system":{"warnings":[{"message":"This model is a Non-IBM Product governed by a third-party license that may impose use restrictions and other obligations. By using this model you agree to its terms as identified in the following URL.","id":"disclaimer_warning","more_info":"https://dataplatform.cloud.ibm.com/docs/content/wsj/analyze-data/fm-models.html?context=wx"},{"message":"The value of 'max_completion_tokens' for this model was set to value 1024","id":"unspecified_max_completion_tokens","additional_properties":{"limit":0,"new_value":1024,"parameter":"max_completion_tokens","value":0}}]}}

                        id: 2
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"type":"function","function":{"name":"sum","arguments":"{\\""}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.227Z"}

                        id: 3
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"type":"function","function":{"name":"","arguments":"first"}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.237Z"}

                        id: 4
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"type":"function","function":{"name":"","arguments":"Number"}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.249Z"}

                        id: 5
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"type":"function","function":{"name":"","arguments":"\\":"}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.259Z"}

                        id: 6
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"type":"function","function":{"name":"","arguments":" "}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.270Z"}

                        id: 7
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"type":"function","function":{"name":"","arguments":"2"}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.282Z"}

                        id: 8
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"type":"function","function":{"name":"","arguments":","}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.293Z"}

                        id: 9
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"type":"function","function":{"name":"","arguments":" \\""}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.304Z"}

                        id: 10
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"type":"function","function":{"name":"","arguments":"second"}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.315Z"}

                        id: 11
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"type":"function","function":{"name":"","arguments":"Number"}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.326Z"}

                        id: 12
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"type":"function","function":{"name":"","arguments":"\\":"}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.337Z"}

                        id: 13
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"type":"function","function":{"name":"","arguments":" "}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.349Z"}

                        id: 14
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"type":"function","function":{"name":"","arguments":"2"}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.360Z"}

                        id: 15
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"type":"function","function":{"name":"","arguments":"}"}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.371Z"}

                        id: 16
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":1,"type":"function","function":{"name":"subtraction","arguments":"{\\""}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.494Z"}

                        id: 17
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":1,"type":"function","function":{"name":"","arguments":"first"}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.505Z"}

                        id: 18
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":1,"type":"function","function":{"name":"","arguments":"Number"}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.516Z"}

                        id: 19
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":1,"type":"function","function":{"name":"","arguments":"\\":"}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.527Z"}

                        id: 20
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":1,"type":"function","function":{"name":"","arguments":" "}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.538Z"}

                        id: 21
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":1,"type":"function","function":{"name":"","arguments":"4"}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.549Z"}

                        id: 22
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":1,"type":"function","function":{"name":"","arguments":","}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.560Z"}

                        id: 23
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":1,"type":"function","function":{"name":"","arguments":" \\""}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.572Z"}

                        id: 24
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":1,"type":"function","function":{"name":"","arguments":"second"}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.583Z"}

                        id: 25
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":1,"type":"function","function":{"name":"","arguments":"Number"}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.594Z"}

                        id: 26
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":1,"type":"function","function":{"name":"","arguments":"\\":"}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.605Z"}

                        id: 27
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":1,"type":"function","function":{"name":"","arguments":" "}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.616Z"}

                        id: 28
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":1,"type":"function","function":{"name":"","arguments":"2"}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.627Z"}

                        id: 29
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":"tool_calls","delta":{"tool_calls":[{"index":1,"type":"function","function":{"name":"","arguments":"}"}}]}}],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.638Z"}

                        id: 30
                        event: message
                        data: {"id":"chatcmpl-75021362a9edcdacca7976b97cc20f0d","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[],"created":1749766697,"model_version":"4.0.0","created_at":"2025-06-12T22:18:18.661Z","usage":{"completion_tokens":49,"prompt_tokens":374,"total_tokens":423}}
                        """)));

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("meta-llama/llama-4-maverick-17b-128e-instruct-fp8")
            .projectId("63dc4cf1-252f-424b-b52d-5cdd9814987f")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .build();


        var messages = List.<ChatMessage>of(
            UserMessage.text("Tell me the result of (2 + 2) - 2")
        );

        var tools = List.of(
            Tool.of(
                "sum",
                "execute the sum of two number",
                JsonSchema.object()
                    .property("firstNumber", JsonSchema.integer())
                    .property("secondNumber", JsonSchema.integer())
                    .build()
            ),
            Tool.of(
                "subtraction",
                "execute the subtraction of two number",
                JsonSchema.object()
                    .property("firstNumber", JsonSchema.integer())
                    .property("secondNumber", JsonSchema.integer())
                    .build()
            )
        );

        List<PartialToolCall> toolFetchers = new ArrayList<>();
        List<CompletedToolCall> toolCalls = new ArrayList<>();

        var chatParameters = ChatParameters.builder()
            .transactionId("my-transaction-id")
            .toolChoiceOption(ToolChoiceOption.REQUIRED)
            .build();

        var chatRequest = ChatRequest.builder()
            .messages(messages)
            .tools(tools)
            .parameters(chatParameters)
            .build();

        CompletableFuture<ChatResponse> result = new CompletableFuture<>();
        chatService.chatStreaming(chatRequest, new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {}

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                result.complete((TextChatResponse) completeResponse);
            }

            @Override
            public void onError(Throwable error) {
                result.completeExceptionally(error);
            }

            @Override
            public void onPartialToolCall(PartialToolCall partialToolCall) {
                toolFetchers.add(partialToolCall);
            }

            @Override
            public void onCompleteToolCall(CompletedToolCall completeToolCall) {
                toolCalls.add(completeToolCall);
            }
        });

        TextChatResponse response = (TextChatResponse) assertDoesNotThrow(() -> result.get(3, TimeUnit.SECONDS));
        assertNotNull(response);
        assertEquals(1749766697, response.created());
        assertEquals("2025-06-12T22:18:18.126Z", response.createdAt());
        assertEquals("chatcmpl-75021362a9edcdacca7976b97cc20f0d", response.id());
        assertEquals("meta-llama/llama-4-maverick-17b-128e-instruct-fp8", response.model());
        assertEquals("meta-llama/llama-4-maverick-17b-128e-instruct-fp8", response.modelId());
        assertEquals("4.0.0", response.modelVersion());
        assertEquals("chat.completion.chunk", response.object());
        assertNotNull(response.usage());
        assertEquals(49, response.usage().completionTokens());
        assertEquals(374, response.usage().promptTokens());
        assertEquals(423, response.usage().totalTokens());
        assertNotNull(response.choices());
        assertEquals(1, response.choices().size());
        assertEquals(0, response.choices().get(0).index());
        assertEquals("tool_calls", response.choices().get(0).finishReason());
        assertNotNull(response.choices().get(0).message());
        assertNull(response.choices().get(0).message().content());
        assertNull(response.choices().get(0).message().refusal());
        assertEquals("assistant", response.choices().get(0).message().role());
        assertEquals(2, response.choices().get(0).message().toolCalls().size());
        // If tool_choice_option is "required" watsonx doesn't return the id, so it will be autogenerated.
        assertNotNull(response.choices().get(0).message().toolCalls().get(0).id());
        assertEquals(0, response.choices().get(0).message().toolCalls().get(0).index());
        assertEquals("function", response.choices().get(0).message().toolCalls().get(0).type());
        assertEquals("sum", response.choices().get(0).message().toolCalls().get(0).function().name());
        assertEquals("{\"firstNumber\": 2, \"secondNumber\": 2}",
            response.choices().get(0).message().toolCalls().get(0).function().arguments());
        // If tool_choice_option is "required" watsonx doesn't return the id, so it will be autogenerated.
        assertNotNull(response.choices().get(0).message().toolCalls().get(1).id());
        assertEquals(1, response.choices().get(0).message().toolCalls().get(1).index());
        assertEquals("function", response.choices().get(0).message().toolCalls().get(1).type());
        assertEquals("subtraction", response.choices().get(0).message().toolCalls().get(1).function().name());
        assertEquals("{\"firstNumber\": 4, \"secondNumber\": 2}",
            response.choices().get(0).message().toolCalls().get(1).function().arguments());

        assertEquals(28, toolFetchers.size());
        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 0, null, "sum", "{\"")),
            toJson(toolFetchers.get(0)),
            true
        );
        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 0, null, "sum", "first")),
            toJson(toolFetchers.get(1)),
            true
        );
        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 0, null, "sum", "Number")),
            toJson(toolFetchers.get(2)),
            true
        );
        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 0, null, "sum", "\":")),
            toJson(toolFetchers.get(3)),
            true
        );
        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 0, null, "sum", " ")),
            toJson(toolFetchers.get(4)),
            true
        );
        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 0, null, "sum", "2")),
            toJson(toolFetchers.get(5)),
            true
        );
        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 0, null, "sum", ",")),
            toJson(toolFetchers.get(6)),
            true
        );
        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 0, null, "sum", " \"")),
            toJson(toolFetchers.get(7)),
            true
        );
        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 0, null, "sum", "second")),
            toJson(toolFetchers.get(8)),
            true
        );
        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 0, null, "sum", "Number")),
            toJson(toolFetchers.get(9)),
            true
        );
        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 0, null, "sum", "\":")),
            toJson(toolFetchers.get(10)),
            true
        );
        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 0, null, "sum", " ")),
            toJson(toolFetchers.get(11)),
            true
        );
        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 0, null, "sum", "2")),
            toJson(toolFetchers.get(12)),
            true
        );
        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 0, null, "sum", "}")),
            toJson(toolFetchers.get(13)),
            true
        );


        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 1, null, "subtraction", "{\"")),
            toJson(toolFetchers.get(14)),
            true
        );
        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 1, null, "subtraction", "first")),
            toJson(toolFetchers.get(15)),
            true
        );
        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 1, null, "subtraction", "Number")),
            toJson(toolFetchers.get(16)),
            true
        );
        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 1, null, "subtraction", "\":")),
            toJson(toolFetchers.get(17)),
            true
        );
        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 1, null, "subtraction", " ")),
            toJson(toolFetchers.get(18)),
            true
        );
        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 1, null, "subtraction", "4")),
            toJson(toolFetchers.get(19)),
            true
        );
        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 1, null, "subtraction", ",")),
            toJson(toolFetchers.get(20)),
            true
        );
        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 1, null, "subtraction", " \"")),
            toJson(toolFetchers.get(21)),
            true
        );
        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 1, null, "subtraction", "second")),
            toJson(toolFetchers.get(22)),
            true
        );
        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 1, null, "subtraction", "Number")),
            toJson(toolFetchers.get(23)),
            true
        );
        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 1, null, "subtraction", "\":")),
            toJson(toolFetchers.get(24)),
            true
        );
        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 1, null, "subtraction", " ")),
            toJson(toolFetchers.get(25)),
            true
        );
        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 1, null, "subtraction", "2")),
            toJson(toolFetchers.get(26)),
            true
        );
        JSONAssert.assertEquals(
            toJson(new PartialToolCall("chatcmpl-75021362a9edcdacca7976b97cc20f0d", 0, 1, null, "subtraction", "}")),
            toJson(toolFetchers.get(27)),
            true
        );

        assertEquals(2, toolCalls.size());
        assertEquals(0, toolCalls.get(0).toolCall().index());
        assertNotNull(toolCalls.get(0).toolCall().id());
        assertEquals("function", toolCalls.get(0).toolCall().type());
        assertEquals(new FunctionCall("sum", "{\"firstNumber\": 2, \"secondNumber\": 2}"), toolCalls.get(0).toolCall().function());

        assertEquals(1, toolCalls.get(1).toolCall().index());
        assertNotNull(toolCalls.get(1).toolCall().id());
        assertEquals("function", toolCalls.get(1).toolCall().type());
        assertEquals(new FunctionCall("subtraction", "{\"firstNumber\": 4, \"secondNumber\": 2}"), toolCalls.get(1).toolCall().function());
    }

    @Test
    void should_handle_error_in_chat_streaming() throws Exception {

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(4, 200)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"chatcmpl-5d8c131decbb6978cba5df10267aa3ff","object":"chat.completion.chunk","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8", "model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":""}}],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.541Z","system":{"warnings":[{"message":"This model is a Non-IBM Product governed by a third-party license that may impose use restrictions and other obligations. By using this model you agree to its terms as identified in the following URL.","id":"disclaimer_warning","more_info":"https://dataplatform.cloud.ibm.com/docs/content/wsj/analyze-data/fm-models.html?context=wx"}]}}

                        id: 2
                        event: message
                        data: {"id":"chatcmpl-5d8c131decbb6978cba5df10267aa3ff","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"content":"C"}}],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.542Z"}

                        id: 3
                        event: message
                        data: {"id"}

                        id: 4
                        event: message
                        data: {"id":"chatcmpl-5d8c131decbb6978cba5df10267aa3ff","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"content":"iao"}}],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.552Z"}
                        """)));

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("meta-llama/llama-4-maverick-17b-128e-instruct-fp8")
            .projectId("63dc4cf1-252f-424b-b52d-5cdd9814987f")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .logResponses(true)
            .build();

        AtomicInteger counter = new AtomicInteger();
        CompletableFuture<ChatResponse> result = new CompletableFuture<>();

        var mockChatHandler = mock(ChatHandler.class);
        doAnswer(invocation -> {
            String partialResponse = invocation.getArgument(0);
            assertNotNull(partialResponse);
            counter.incrementAndGet();
            return null;
        }).when(mockChatHandler).onPartialResponse(anyString(), any());

        doAnswer(invocation -> {
            ChatResponse completeResponse = invocation.getArgument(0);
            result.complete((TextChatResponse) completeResponse);
            return null;
        }).when(mockChatHandler).onCompleteResponse(any());

        doAnswer(invocation -> {
            Throwable error = invocation.getArgument(0);
            assertInstanceOf(JsonException.class, error);
            counter.incrementAndGet();
            return null;
        }).when(mockChatHandler).onError(any());

        InOrder inOrder = inOrder(mockChatHandler);

        chatService.chatStreaming(List.of(UserMessage.text("Hello")), mockChatHandler);

        var response = result.get(3, TimeUnit.SECONDS);

        inOrder.verify(mockChatHandler).onPartialResponse(eq("C"), any());
        inOrder.verify(mockChatHandler).onError(any(JsonException.class));
        inOrder.verify(mockChatHandler).onPartialResponse(eq("iao"), any());
        inOrder.verify(mockChatHandler).onCompleteResponse(any());

        assertEquals(3, counter.get());
        assertEquals("Ciao", response.toAssistantMessage().content());
    }

    @Test
    void should_throw_exception_when_on_complete_handler_fails() throws Exception {

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"chatcmpl-5d8c131decbb6978cba5df10267aa3ff","object":"chat.completion.chunk","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8", "model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":""}}],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.541Z","system":{"warnings":[{"message":"This model is a Non-IBM Product governed by a third-party license that may impose use restrictions and other obligations. By using this model you agree to its terms as identified in the following URL.","id":"disclaimer_warning","more_info":"https://dataplatform.cloud.ibm.com/docs/content/wsj/analyze-data/fm-models.html?context=wx"}]}}
                        """)));

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("meta-llama/llama-4-maverick-17b-128e-instruct-fp8")
            .projectId("63dc4cf1-252f-424b-b52d-5cdd9814987f")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .logResponses(true)
            .build();

        CompletableFuture<ChatResponse> result = new CompletableFuture<>();
        chatService.chatStreaming(List.of(UserMessage.text("Hello")), new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {}

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                throw new RuntimeException("Error in onComplete handler");
            }

            @Override
            public void onError(Throwable error) {
                result.completeExceptionally(error);
            }

            @Override
            public void onPartialToolCall(PartialToolCall partialToolCall) {
                fail();
            }

            @Override
            public void onCompleteToolCall(CompletedToolCall completeToolCall) {
                fail();
            }
        });

        var ex = assertThrows(ExecutionException.class, () -> result.get(3, TimeUnit.SECONDS));
        assertEquals("Error in onComplete handler", ex.getCause().getMessage());
    }

    @Test
    @MockitoSettings(strictness = Strictness.LENIENT)
    void should_validate_chat_service_parameters_and_throw_exceptions() {

        var chatHandler = new ChatHandler() {
            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {}

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {}

            @Override
            public void onError(Throwable error) {}
        };

        var ex = assertThrows(NullPointerException.class, () -> AssistantMessage.text(null));
        assertEquals("Either content, toolCalls or refusal must be specified", ex.getMessage());

        var image = Image.of("jpeg", "mock");
        assertEquals("auto", image.detail());
        assertNotNull(image.url());

        image = Image.of("jpeg", "mock", Detail.HIGH);
        assertEquals("high", image.detail());
        assertNotNull(image.url());

        var imageContent = ImageContent.of("jpeg", "mock", Detail.LOW);
        assertEquals("image_url", imageContent.type());
        assertEquals("low", imageContent.imageUrl().detail());
        assertEquals("data:jpeg;base64,mock", imageContent.imageUrl().url());

        ex = assertThrows(NullPointerException.class, () -> ChatService.builder()
            .projectId("test")
            .authenticator(mockAuthenticator)
            .baseUrl(URI.create("http://localhost:8080"))
            .build());
        assertEquals("The modelId must be provided", ex.getMessage());


        ex = assertThrows(NullPointerException.class, () -> ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("test")
            .baseUrl(URI.create("http://localhost:8080"))
            .build());
        assertEquals("Either projectId or spaceId must be provided", ex.getMessage());

        withWatsonxServiceMock(() -> {
            var chatService = ChatService.builder()
                .authenticator(mockAuthenticator)
                .modelId("model-id")
                .projectId("project-id")
                .baseUrl(CloudRegion.DALLAS)
                .build();

            var chatParameters = ChatParameters.builder().build();

            var ex2 = assertThrows(NullPointerException.class, () -> chatService.chat(null, chatParameters));
            assertEquals("messages cannot be null", ex2.getMessage());
            ex2 =
                assertThrows(NullPointerException.class, () -> chatService.chatStreaming(null, chatParameters, chatHandler));
            assertEquals("messages cannot be null", ex2.getMessage());
        });
    }

    @Test
    void should_throw_model_not_supported_exception_for_invalid_model_in_chat_streaming() throws Exception {

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse()
                .withStatus(404)
                .withHeader("Content-Type", "application/json")
                .withBody("""
                    {
                        "errors": [
                            {
                                "code": "model_not_supported",
                                "message": "Model 'doesn't exist' is not supported",
                                "more_info": "https://cloud.ibm.com/apidocs/watsonx-ai#text-chat-stream"
                            }
                        ],
                        "trace": "245ff8904f4aaf0fdaedc0bf05e2e45b",
                        "status_code": 404
                    }""")));

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("notExist")
            .projectId("project-id")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .build();

        CompletableFuture<ChatResponse> result = new CompletableFuture<>();
        ChatRequest chatRequest = ChatRequest.builder()
            .messages(UserMessage.text("fail"))
            .build();

        chatService.chatStreaming(chatRequest, new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {
                fail("Should not be called");
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                fail("Should not be called");
            }

            @Override
            public void onError(Throwable error) {
                result.completeExceptionally(error);
            }
        });

        var ex = assertThrows(ExecutionException.class, () -> result.get(3, TimeUnit.SECONDS));
        assertTrue(WatsonxException.class.isInstance(ex.getCause()));
        WatsonxException e = (WatsonxException) ex.getCause();
        assertTrue(e.details().isPresent());
        assertEquals("model_not_supported", e.details().get().errors().get(0).code());
    }

    @Test
    void should_handle_error_event_and_continue_chat_streaming() {

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(2, 10)
                .withBody(
                    """
                        id: 1
                        event: error
                        data: error

                        id: 2
                        event: message
                        data: {"id":"chatcmpl-5d8c131decbb6978cba5df10267aa3ff","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"content":"Hello"}}],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.552Z"}
                        """)));

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("meta-llama/llama-4-maverick-17b-128e-instruct-fp8")
            .projectId("63dc4cf1-252f-424b-b52d-5cdd9814987f")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .build();

        CompletableFuture<Throwable> futureEx = new CompletableFuture<>();
        CompletableFuture<String> futureMessage = new CompletableFuture<>();
        chatService.chatStreaming("Hello", new ChatHandler() {
            private StringBuilder builder = new StringBuilder();

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {
                builder.append(partialResponse);
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                futureMessage.complete(builder.toString());
            }

            @Override
            public void onError(Throwable error) {
                futureEx.completeExceptionally(error);
            }
        });

        try {
            futureEx.get(3, TimeUnit.SECONDS);
        } catch (Exception e) {
            var ex = assertInstanceOf(RuntimeException.class, e.getCause());
            assertEquals("error", ex.getMessage());
        }

        var message = assertDoesNotThrow(() -> futureMessage.get(3, TimeUnit.SECONDS));
        assertEquals("Hello", message);
    }

    @Test
    void should_process_chat_streaming_non_blocking() {

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .withRequestBody(equalToJson(
                """
                    {
                      "model_id": "model-id",
                      "model": "model-id",
                      "project_id": "project-id",
                      "messages": [
                        {
                          "role": "user",
                          "content": [{
                            "type": "text",
                            "text": "Ciao"
                          }]
                        }
                      ]
                    }"""
            ))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(3, 510)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"chatcmpl-5d8c131decbb6978cba5df10267aa3ff","object":"chat.completion.chunk","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8", "model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":""}}],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.541Z","system":{"warnings":[{"message":"This model is a Non-IBM Product governed by a third-party license that may impose use restrictions and other obligations. By using this model you agree to its terms as identified in the following URL.","id":"disclaimer_warning","more_info":"https://dataplatform.cloud.ibm.com/docs/content/wsj/analyze-data/fm-models.html?context=wx"}]}}

                        id: 2
                        event: message
                        data: {"id":"chatcmpl-5d8c131decbb6978cba5df10267aa3ff","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"content":"C"}}],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.542Z"}

                        id: 3
                        event: message
                        data: {"id":"chatcmpl-5d8c131decbb6978cba5df10267aa3ff","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"content":"iao"}}],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.552Z"}
                        """)));

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .withRequestBody(equalToJson(
                """
                    {
                      "model_id": "model-id",
                      "model": "model-id",
                      "project_id": "project-id",
                      "messages": [
                        {
                          "role": "user",
                          "content": [{
                            "type": "text",
                            "text": "Hello"
                          }]
                        }
                      ]
                    }"""
            ))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(3, 10)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"chatcmpl-5d8c131decbb6978cba5df10267aa3ff","object":"chat.completion.chunk","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8", "model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":""}}],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.541Z","system":{"warnings":[{"message":"This model is a Non-IBM Product governed by a third-party license that may impose use restrictions and other obligations. By using this model you agree to its terms as identified in the following URL.","id":"disclaimer_warning","more_info":"https://dataplatform.cloud.ibm.com/docs/content/wsj/analyze-data/fm-models.html?context=wx"}]}}

                        id: 2
                        event: message
                        data: {"id":"chatcmpl-5d8c131decbb6978cba5df10267aa3ff","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"content":"He"}}],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.542Z"}

                        id: 3
                        event: message
                        data: {"id":"chatcmpl-5d8c131decbb6978cba5df10267aa3ff","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"content":"llo"}}],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.552Z"}
                        """)));

        List<String> listResult = Collections.synchronizedList(new ArrayList<>());


        var executor = Executors.newCachedThreadPool();

        when(mockAuthenticator.tokenAsync()).thenReturn(CompletableFuture.completedFuture("my-token"));

        var chatService = ChatService.builder()
            .baseUrl("http://localhost:%s".formatted(wireMock.getPort()))
            .authenticator(mockAuthenticator)
            .projectId("project-id")
            .modelId("model-id")
            .build();

        List<CompletableFuture<Boolean>> futures = Collections.synchronizedList(new ArrayList<>());

        var chatHandler = new ChatHandler() {
            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {
                var nextTimeout = partialResponse.equals("C") ? Duration.ofMillis(500) : null;
                if (nonNull(nextTimeout))
                    futures.add(CompletableFuture.supplyAsync(
                        () -> listResult.add(partialResponse),
                        CompletableFuture.delayedExecutor(nextTimeout.toMillis(), TimeUnit.MILLISECONDS, executor)));
                else
                    futures.add(CompletableFuture.completedFuture(listResult.add(partialResponse)));
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {}

            @Override
            public void onError(Throwable error) {
                fail(error);
            }
        };

        CompletableFuture.allOf(
            chatService.chatStreaming(List.of(UserMessage.text("Ciao")), chatHandler),
            chatService.chatStreaming(List.of(UserMessage.text("Hello")), chatHandler)).join();

        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
        assertEquals(List.of("He", "llo", "iao", "C"), listResult);
    }


    @Test
    void should_retry_async_interceptors_until_success() {

        List<WatsonxError.Error> errors =
            List.of(new WatsonxError.Error("authentication_token_expired", "Failed to authenticate the request due to an expired token", ""));
        WatsonxError detail = new WatsonxError(401, "57ed27e71f8e27dc25f00800a80b9529", errors);

        String FIRST_CALL = """
            {
              "model_id" : "model-id",
              "model": "model-id",
              "project_id" : "project-id",
              "messages" : [ {
                "role" : "user",
                "content" : [ {
                  "type" : "text",
                  "text" : "Hello 1"
                } ]
              } ]
            }""";

        String SECOND_CALL = """
            {
              "model_id" : "model-id",
              "model": "model-id",
              "project_id" : "project-id",
              "messages" : [ {
                "role" : "user",
                "content" : [ {
                  "type" : "text",
                  "text" : "Hello 2"
                } ]
              } ]
            }""";

        when(mockAuthenticator.tokenAsync())
            .thenReturn(
                failedFuture(new AuthenticationTokenExpiredException("Failed to authenticate the request due to an expired token", 401, detail)))
            .thenReturn(completedFuture("my-super-token"));

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=" + API_VERSION)
            .inScenario("RetryScenario")
            .whenScenarioStateIs(Scenario.STARTED)
            .withRequestBody(equalToJson(FIRST_CALL))
            .willReturn(aResponse().withStatus(429))
            .willSetStateTo("SecondAttempt"));

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=" + API_VERSION)
            .inScenario("RetryScenario")
            .whenScenarioStateIs("SecondAttempt")
            .withRequestBody(equalToJson(FIRST_CALL))
            .willReturn(aResponse().withStatus(503))
            .willSetStateTo("ThirdAttempt"));

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=" + API_VERSION)
            .inScenario("RetryScenario")
            .whenScenarioStateIs("ThirdAttempt")
            .withRequestBody(equalToJson(FIRST_CALL))
            .willReturn(aResponse().withStatus(504))
            .willSetStateTo("FourthAttempt"));

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=" + API_VERSION)
            .inScenario("RetryScenario")
            .whenScenarioStateIs("FourthAttempt")
            .withRequestBody(equalToJson(FIRST_CALL))
            .willReturn(aResponse().withStatus(520))
            .willSetStateTo("FinalAttempt"));

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=" + API_VERSION)
            .inScenario("RetryScenario")
            .whenScenarioStateIs("FinalAttempt")
            .withRequestBody(equalToJson(FIRST_CALL))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(3, 200)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"chatcmpl-5d8c131decbb6978cba5df10267aa3ff","object":"chat.completion.chunk","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8", "model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":""}}],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.541Z","system":{"warnings":[{"message":"This model is a Non-IBM Product governed by a third-party license that may impose use restrictions and other obligations. By using this model you agree to its terms as identified in the following URL.","id":"disclaimer_warning","more_info":"https://dataplatform.cloud.ibm.com/docs/content/wsj/analyze-data/fm-models.html?context=wx"}]}}

                        id: 2
                        event: message
                        data: {"id":"chatcmpl-5d8c131decbb6978cba5df10267aa3ff","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"content":"He"}}],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.542Z"}

                        id: 3
                        event: message
                        data: {"id":"chatcmpl-5d8c131decbb6978cba5df10267aa3ff","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"content":"llo"}}],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.552Z"}
                        """)));

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=" + API_VERSION)
            .inScenario("RetryScenario2")
            .whenScenarioStateIs(Scenario.STARTED)
            .withRequestBody(equalToJson(SECOND_CALL))
            .willReturn(aResponse().withStatus(429))
            .willSetStateTo("SecondAttempt"));

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=" + API_VERSION)
            .inScenario("RetryScenario2")
            .whenScenarioStateIs("SecondAttempt")
            .withRequestBody(equalToJson(SECOND_CALL))
            .willReturn(aResponse().withStatus(503))
            .willSetStateTo("ThirdAttempt"));

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=" + API_VERSION)
            .inScenario("RetryScenario2")
            .whenScenarioStateIs("ThirdAttempt")
            .withRequestBody(equalToJson(SECOND_CALL))
            .willReturn(aResponse().withStatus(504))
            .willSetStateTo("FourthAttempt"));

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=" + API_VERSION)
            .inScenario("RetryScenario2")
            .whenScenarioStateIs("FourthAttempt")
            .withRequestBody(equalToJson(SECOND_CALL))
            .willReturn(aResponse().withStatus(520))
            .willSetStateTo("FinalAttempt"));

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=" + API_VERSION)
            .inScenario("RetryScenario2")
            .whenScenarioStateIs("FinalAttempt")
            .withRequestBody(equalToJson(SECOND_CALL))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(3, 200)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"chatcmpl-5d8c131decbb6978cba5df10267aa3ff","object":"chat.completion.chunk","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8", "model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":""}}],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.541Z","system":{"warnings":[{"message":"This model is a Non-IBM Product governed by a third-party license that may impose use restrictions and other obligations. By using this model you agree to its terms as identified in the following URL.","id":"disclaimer_warning","more_info":"https://dataplatform.cloud.ibm.com/docs/content/wsj/analyze-data/fm-models.html?context=wx"}]}}

                        id: 2
                        event: message
                        data: {"id":"chatcmpl-5d8c131decbb6978cba5df10267aa3ff","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"content":"He"}}],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.542Z"}

                        id: 3
                        event: message
                        data: {"id":"chatcmpl-5d8c131decbb6978cba5df10267aa3ff","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"content":"llo"}}],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.552Z"}

                        id: 4
                        event: close
                        data: {}
                        """)));

        var chatService = ChatService.builder()
            .baseUrl("http://localhost:%d".formatted(wireMock.getPort()))
            .authenticator(mockAuthenticator)
            .modelId("model-id")
            .projectId("project-id")
            .build();

        assertDoesNotThrow(() -> CompletableFuture.allOf(
            chatService.chatStreaming("Hello 1", mock(ChatHandler.class)),
            chatService.chatStreaming("Hello 2", mock(ChatHandler.class))
        ).get(8, TimeUnit.SECONDS));
        int count = wireMock.findAll(postRequestedFor(urlMatching("/ml/v1/text/chat_stream.*"))).size();
        assertEquals(10, count);
    }

    @Test
    @EnabledForJreRange(max = JRE.JAVA_20)
    void should_use_correct_executors() throws Exception {

        String BODY = new String(ClassLoader.getSystemResourceAsStream("granite_thinking_streaming_response.txt").readAllBytes());

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(5, 200)
                .withBody(BODY)));

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-token"));

        var chatService = ChatService.builder()
            .baseUrl("http://localhost:%s".formatted(wireMock.getPort()))
            .authenticator(mockAuthenticator)
            .projectId("project-id")
            .modelId("model-id")
            .build();

        var chatRequest = ChatRequest.builder()
            .messages(ControlMessage.of("thinking"), UserMessage.text("Hello"))
            .thinking(Thinking.of(ExtractionTags.of(new Think("<think>", "</think>"), new Response("<response>", "</response>"))))
            .build();

        CompletableFuture<ChatResponse> result = new CompletableFuture<>();
        chatService.chatStreaming(chatRequest, new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {
                assertTrue(Thread.currentThread().getName().startsWith("thread"));
                assertNotNull(partialResponse);
                assertNotNull(partialChatResponse);
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                assertTrue(Thread.currentThread().getName().startsWith("thread"));
                result.complete((TextChatResponse) completeResponse);
            }

            @Override
            public void onError(Throwable error) {
                assertTrue(Thread.currentThread().getName().startsWith("thread"));
                assertInstanceOf(JsonException.class, error);
            }

            @Override
            public void onPartialThinking(String partialThinking, PartialChatResponse partialChatResponse) {
                assertTrue(Thread.currentThread().getName().startsWith("thread"));
                assertNotNull(partialThinking);
                assertNotNull(partialChatResponse);
            }
        });

        assertDoesNotThrow(() -> result.get(3, TimeUnit.SECONDS));
    }

    @Test
    void should_apply_message_interceptor_to_the_complete_streaming_message() {

        String REQUEST = """
            {
                "model_id": "ibm/granite-4-h-small",
                "model": "ibm/granite-4-h-small",
                "project_id": "project-id",
                "messages": [
                    {
                        "role": "user",
                        "content": [
                            {
                                "type": "text",
                                "text": "How are you?"
                            }
                        ]
                    }
                ]
            }""";

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withRequestBody(equalToJson(REQUEST))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(20, 200)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"chatcmpl-1677d3cfb8fb41ffa1de5bdb9ea32a3c","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":""}}],"created":1764692529,"model_version":"4.0.0","created_at":"2025-12-02T16:22:09.590Z","system":{"warnings":[{"message":"The value of 'max_tokens' for this model was set to value 1024","id":"unspecified_max_token","additional_properties":{"limit":0,"new_value":1024,"parameter":"max_tokens","value":0}}]}}

                        id: 2
                        event: message
                        data: {"id":"chatcmpl-1677d3cfb8fb41ffa1de5bdb9ea32a3c","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"content":"Hello"}}],"created":1764692529,"model_version":"4.0.0","created_at":"2025-12-02T16:22:09.590Z"}

                        id: 3
                        event: message
                        data: {"id":"chatcmpl-1677d3cfb8fb41ffa1de5bdb9ea32a3c","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"content":"!"}}],"created":1764692529,"model_version":"4.0.0","created_at":"2025-12-02T16:22:09.610Z"}

                        id: 4
                        event: message
                        data: {"id":"chatcmpl-1677d3cfb8fb41ffa1de5bdb9ea32a3c","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"content":" I"}}],"created":1764692529,"model_version":"4.0.0","created_at":"2025-12-02T16:22:09.629Z"}

                        id: 5
                        event: message
                        data: {"id":"chatcmpl-1677d3cfb8fb41ffa1de5bdb9ea32a3c","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"content":"'m"}}],"created":1764692529,"model_version":"4.0.0","created_at":"2025-12-02T16:22:09.651Z"}

                        id: 6
                        event: message
                        data: {"id":"chatcmpl-1677d3cfb8fb41ffa1de5bdb9ea32a3c","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"content":" doing"}}],"created":1764692529,"model_version":"4.0.0","created_at":"2025-12-02T16:22:09.670Z"}

                        id: 7
                        event: message
                        data: {"id":"chatcmpl-1677d3cfb8fb41ffa1de5bdb9ea32a3c","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"content":" well"}}],"created":1764692529,"model_version":"4.0.0","created_at":"2025-12-02T16:22:09.689Z"}

                        id: 8
                        event: message
                        data: {"id":"chatcmpl-1677d3cfb8fb41ffa1de5bdb9ea32a3c","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"content":","}}],"created":1764692529,"model_version":"4.0.0","created_at":"2025-12-02T16:22:09.711Z"}

                        id: 9
                        event: message
                        data: {"id":"chatcmpl-1677d3cfb8fb41ffa1de5bdb9ea32a3c","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"content":" thank"}}],"created":1764692529,"model_version":"4.0.0","created_at":"2025-12-02T16:22:09.729Z"}

                        id: 10
                        event: message
                        data: {"id":"chatcmpl-1677d3cfb8fb41ffa1de5bdb9ea32a3c","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"content":" you"}}],"created":1764692529,"model_version":"4.0.0","created_at":"2025-12-02T16:22:09.749Z"}

                        id: 11
                        event: message
                        data: {"id":"chatcmpl-1677d3cfb8fb41ffa1de5bdb9ea32a3c","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"content":"."}}],"created":1764692529,"model_version":"4.0.0","created_at":"2025-12-02T16:22:09.770Z"}

                        id: 12
                        event: message
                        data: {"id":"chatcmpl-1677d3cfb8fb41ffa1de5bdb9ea32a3c","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"content":" How"}}],"created":1764692529,"model_version":"4.0.0","created_at":"2025-12-02T16:22:09.789Z"}

                        id: 13
                        event: message
                        data: {"id":"chatcmpl-1677d3cfb8fb41ffa1de5bdb9ea32a3c","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"content":" can"}}],"created":1764692529,"model_version":"4.0.0","created_at":"2025-12-02T16:22:09.808Z"}

                        id: 14
                        event: message
                        data: {"id":"chatcmpl-1677d3cfb8fb41ffa1de5bdb9ea32a3c","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"content":" I"}}],"created":1764692529,"model_version":"4.0.0","created_at":"2025-12-02T16:22:09.831Z"}

                        id: 15
                        event: message
                        data: {"id":"chatcmpl-1677d3cfb8fb41ffa1de5bdb9ea32a3c","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"content":" assist"}}],"created":1764692529,"model_version":"4.0.0","created_at":"2025-12-02T16:22:09.851Z"}

                        id: 16
                        event: message
                        data: {"id":"chatcmpl-1677d3cfb8fb41ffa1de5bdb9ea32a3c","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"content":" you"}}],"created":1764692529,"model_version":"4.0.0","created_at":"2025-12-02T16:22:09.870Z"}

                        id: 17
                        event: message
                        data: {"id":"chatcmpl-1677d3cfb8fb41ffa1de5bdb9ea32a3c","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"content":" today"}}],"created":1764692529,"model_version":"4.0.0","created_at":"2025-12-02T16:22:09.891Z"}

                        id: 18
                        event: message
                        data: {"id":"chatcmpl-1677d3cfb8fb41ffa1de5bdb9ea32a3c","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"content":"?"}}],"created":1764692529,"model_version":"4.0.0","created_at":"2025-12-02T16:22:09.910Z"}

                        id: 19
                        event: message
                        data: {"id":"chatcmpl-1677d3cfb8fb41ffa1de5bdb9ea32a3c","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":"stop","delta":{"content":""}}],"created":1764692529,"model_version":"4.0.0","created_at":"2025-12-02T16:22:09.928Z"}

                        id: 20
                        event: message
                        data: {"id":"chatcmpl-1677d3cfb8fb41ffa1de5bdb9ea32a3c","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[],"created":1764692529,"model_version":"4.0.0","created_at":"2025-12-02T16:22:09.928Z","usage":{"completion_tokens":18,"prompt_tokens":190,"total_tokens":208}}
                        """)));


        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("ibm/granite-4-h-small")
            .projectId("project-id")
            .logResponses(true)
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .toolInterceptor((ctx, fc) -> fc)
            .messageInterceptor((ctx, message) -> "I don't feel good.")
            .build();

        CompletableFuture<ChatResponse> result = new CompletableFuture<>();
        List<String> partialResponses = new ArrayList<>();
        var future = chatService.chatStreaming("How are you?", new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {
                partialResponses.add(partialResponse);
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                result.complete((TextChatResponse) completeResponse);
            }

            @Override
            public void onError(Throwable error) {
                result.completeExceptionally(error);
            }
        });

        var chatResponse = assertDoesNotThrow(() -> result.get(3, TimeUnit.SECONDS));
        var returnedResponse = assertDoesNotThrow(() -> future.get(3, TimeUnit.SECONDS));
        var assistantMessage = chatResponse.toAssistantMessage();

        assertEquals("I don't feel good.", assistantMessage.content());
        assertEquals("I don't feel good.", returnedResponse.toAssistantMessage().content());
        assertFalse(assistantMessage.hasToolCalls());
        assertEquals(
            "Hello! I'm doing well, thank you. How can I assist you today?",
            partialResponses.stream().collect(Collectors.joining()));
    }

    @Test
    void should_call_tool_interceptor_correctly_in_streaming() {

        String REQUEST = """
            {
                "model_id": "ibm/granite-4-h-small",
                "model": "ibm/granite-4-h-small",
                "project_id": "project-id",
                "messages": [
                    {
                        "role": "user",
                        "content": [
                            {
                                "type": "text",
                                "text": "What time is it in Italy?"
                            }
                        ]
                    }
                ],
                "tools": [
                    {
                        "type": "function",
                        "function": {
                            "name": "get_current_time",
                            "parameters": {
                                "type": "object",
                                "properties": {
                                    "country": {
                                        "type": "string"
                                    }
                                }
                            }
                        }
                    }
                ]
            }""";

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withRequestBody(equalToJson(REQUEST))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(4, 200)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"chatcmpl-xyz","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":""}}]}

                        id: 2
                        event: message
                        data: {"id":"chatcmpl-xyz","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"id":"chatcmpl-tool-1","type":"function","function":{"name":"get_current_time","arguments":""}}]}}]}

                        id: 3
                        event: message
                        data: {"id":"chatcmpl-xyz","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":"tool_calls","delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"\\"{\\\\n  \\\\\\"country\\\\\\": \\\\\\"Italy\\\\\\"\\\\n}\\""}}]}}]}

                        id: 4
                        event: close
                        data: {"id":"chatcmpl-cc34b5ea3120fa9e07b18c5125d66602","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[],"created":1749764735,"model_version":"3.3.0","created_at":"2025-06-12T21:45:35.565Z","usage":{"completion_tokens":49,"prompt_tokens":319,"total_tokens":368}}
                        """)));


        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("ibm/granite-4-h-small")
            .projectId("project-id")
            .logResponses(true)
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .toolInterceptor((ctx, fc) -> fc.withName("new_name").withArguments(Json.fromJson(fc.arguments(), String.class)))
            .build();


        var tools = Tool.of("get_current_time", JsonSchema.object().property("country", JsonSchema.string()));
        var messages = List.<ChatMessage>of(UserMessage.text("What time is it in Italy?"));

        List<PartialToolCall> toolFetchers = new ArrayList<>();
        List<CompletedToolCall> toolCalls = new ArrayList<>();
        CompletableFuture<ChatResponse> result = new CompletableFuture<>();
        chatService.chatStreaming(messages, List.of(tools), new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {}

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                result.complete((TextChatResponse) completeResponse);
            }

            @Override
            public void onError(Throwable error) {
                result.completeExceptionally(error);
            }

            @Override
            public void onPartialToolCall(PartialToolCall partialToolCall) {
                toolFetchers.add(partialToolCall);
            }

            @Override
            public void onCompleteToolCall(CompletedToolCall completeToolCall) {
                toolCalls.add(completeToolCall);
            }
        });

        TextChatResponse response = (TextChatResponse) assertDoesNotThrow(() -> result.get(3, TimeUnit.SECONDS));
        AssistantMessage assistantMessage = response.toAssistantMessage();
        JSONAssert.assertEquals("""
            {
                "index": 0,
                "id": "chatcmpl-tool-1",
                "type": "function",
                "function": {
                    "name": "new_name",
                    "arguments" : "{\\n  \\"country\\": \\"Italy\\"\\n}"
                }
            }""",
            Json.toJson(assistantMessage.toolCalls().get(0)),
            true
        );
        assistantMessage.processTools((toolName, toolArgs) -> {
            assertEquals("new_name", toolName);
            JSONAssert.assertEquals("{ \"country\": \"Italy\" }", Json.toJson(toolArgs), true);
            return false;
        });

        assertEquals(1, toolCalls.size());
        JSONAssert.assertEquals("""
            {
                "index": 0,
                "id": "chatcmpl-tool-1",
                "type": "function",
                "function": {
                    "name": "new_name",
                    "arguments" : "{\\n  \\"country\\": \\"Italy\\"\\n}"
                }
            }""",
            Json.toJson(toolCalls.get(0).toolCall()),
            true
        );

        assertEquals(
            "\"{\\n  \\\"country\\\": \\\"Italy\\\"\\n}\"",
            toolFetchers.stream().map(PartialToolCall::arguments).collect(Collectors.joining()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void should_call_tool_interceptor_only_two_times_in_streaming() {
        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(25, 50)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"chatcmpl-0c239eb5-f88e-44ae-80e4-7ff2dd010256---213c98b8196585142f3018f0a6c31fde---57f182f8-175f-401a-ae5e-6bd4d577d25c","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":""}}],"created":1764884186,"model_version":"1.0.0","created_at":"2025-12-04T21:36:26.494Z","system":{"warnings":[{"message":"This model is a Non-IBM Product governed by a third-party license that may impose use restrictions and other obligations. By using this model you agree to its terms as identified in the following URL.","id":"disclaimer_warning","more_info":"https://dataplatform.cloud.ibm.com/docs/content/wsj/analyze-data/fm-models.html?context=wx"},{"message":"The value of 'max_tokens' for this model was set to value 1024","id":"unspecified_max_token","additional_properties":{"limit":0,"new_value":1024,"parameter":"max_tokens","value":0}}]}}

                        id: 2
                        event: message
                        data: {"id":"chatcmpl-0c239eb5-f88e-44ae-80e4-7ff2dd010256---213c98b8196585142f3018f0a6c31fde---57f182f8-175f-401a-ae5e-6bd4d577d25c","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"content":"Saving"}}],"created":1764884186,"model_version":"1.0.0","created_at":"2025-12-04T21:36:26.494Z"}

                        id: 3
                        event: message
                        data: {"id":"chatcmpl-0c239eb5-f88e-44ae-80e4-7ff2dd010256---213c98b8196585142f3018f0a6c31fde---57f182f8-175f-401a-ae5e-6bd4d577d25c","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"content":" to"}}],"created":1764884186,"model_version":"1.0.0","created_at":"2025-12-04T21:36:26.505Z"}

                        id: 4
                        event: message
                        data: {"id":"chatcmpl-0c239eb5-f88e-44ae-80e4-7ff2dd010256---213c98b8196585142f3018f0a6c31fde---57f182f8-175f-401a-ae5e-6bd4d577d25c","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"content":" get"}}],"created":1764884186,"model_version":"1.0.0","created_at":"2025-12-04T21:36:26.515Z"}

                        id: 5
                        event: message
                        data: {"id":"chatcmpl-0c239eb5-f88e-44ae-80e4-7ff2dd010256---213c98b8196585142f3018f0a6c31fde---57f182f8-175f-401a-ae5e-6bd4d577d25c","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"content":" the"}}],"created":1764884186,"model_version":"1.0.0","created_at":"2025-12-04T21:36:26.526Z"}

                        id: 6
                        event: message
                        data: {"id":"chatcmpl-0c239eb5-f88e-44ae-80e4-7ff2dd010256---213c98b8196585142f3018f0a6c31fde---57f182f8-175f-401a-ae5e-6bd4d577d25c","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"content":" current"}}],"created":1764884186,"model_version":"1.0.0","created_at":"2025-12-04T21:36:26.537Z"}

                        id: 7
                        event: message
                        data: {"id":"chatcmpl-0c239eb5-f88e-44ae-80e4-7ff2dd010256---213c98b8196585142f3018f0a6c31fde---57f182f8-175f-401a-ae5e-6bd4d577d25c","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"content":" time"}}],"created":1764884186,"model_version":"1.0.0","created_at":"2025-12-04T21:36:26.548Z"}

                        id: 8
                        event: message
                        data: {"id":"chatcmpl-0c239eb5-f88e-44ae-80e4-7ff2dd010256---213c98b8196585142f3018f0a6c31fde---57f182f8-175f-401a-ae5e-6bd4d577d25c","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"content":" in"}}],"created":1764884186,"model_version":"1.0.0","created_at":"2025-12-04T21:36:26.559Z"}

                        id: 9
                        event: message
                        data: {"id":"chatcmpl-0c239eb5-f88e-44ae-80e4-7ff2dd010256---213c98b8196585142f3018f0a6c31fde---57f182f8-175f-401a-ae5e-6bd4d577d25c","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"content":" Italy"}}],"created":1764884186,"model_version":"1.0.0","created_at":"2025-12-04T21:36:26.570Z"}

                        id: 10
                        event: message
                        data: {"id":"chatcmpl-0c239eb5-f88e-44ae-80e4-7ff2dd010256---213c98b8196585142f3018f0a6c31fde---57f182f8-175f-401a-ae5e-6bd4d577d25c","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"content":" and"}}],"created":1764884186,"model_version":"1.0.0","created_at":"2025-12-04T21:36:26.581Z"}

                        id: 11
                        event: message
                        data: {"id":"chatcmpl-0c239eb5-f88e-44ae-80e4-7ff2dd010256---213c98b8196585142f3018f0a6c31fde---57f182f8-175f-401a-ae5e-6bd4d577d25c","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"content":" Germany"}}],"created":1764884186,"model_version":"1.0.0","created_at":"2025-12-04T21:36:26.591Z"}

                        id: 12
                        event: message
                        data: {"id":"chatcmpl-0c239eb5-f88e-44ae-80e4-7ff2dd010256---213c98b8196585142f3018f0a6c31fde---57f182f8-175f-401a-ae5e-6bd4d577d25c","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"content":"..."}}],"created":1764884186,"model_version":"1.0.0","created_at":"2025-12-04T21:36:26.602Z"}

                        id: 13
                        event: message
                        data: {"id":"chatcmpl-0c239eb5-f88e-44ae-80e4-7ff2dd010256---213c98b8196585142f3018f0a6c31fde---57f182f8-175f-401a-ae5e-6bd4d577d25c","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"id":"ENqBTHVxT","type":"function","function":{"name":"get_current_time","arguments":""}}]}}],"created":1764884186,"model_version":"1.0.0","created_at":"2025-12-04T21:36:26.710Z"}

                        id: 14
                        event: message
                        data: {"id":"chatcmpl-0c239eb5-f88e-44ae-80e4-7ff2dd010256---213c98b8196585142f3018f0a6c31fde---57f182f8-175f-401a-ae5e-6bd4d577d25c","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"{\\\"country\\\": \\\"\\\"}"}}]}}],"created":1764884186,"model_version":"1.0.0","created_at":"2025-12-04T21:36:26.785Z"}

                        id: 15
                        event: message
                        data: {"id":"chatcmpl-0c239eb5-f88e-44ae-80e4-7ff2dd010256---213c98b8196585142f3018f0a6c31fde---57f182f8-175f-401a-ae5e-6bd4d577d25c","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"{\\\"country\\\": \\\"Italy\\\"}"}}]}}],"created":1764884186,"model_version":"1.0.0","created_at":"2025-12-04T21:36:26.796Z"}

                        id: 16
                        event: message
                        data: {"id":"chatcmpl-0c239eb5-f88e-44ae-80e4-7ff2dd010256---213c98b8196585142f3018f0a6c31fde---57f182f8-175f-401a-ae5e-6bd4d577d25c","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"{}"}}]}}],"created":1764884186,"model_version":"1.0.0","created_at":"2025-12-04T21:36:26.807Z"}

                        id: 17
                        event: message
                        data: {"id":"chatcmpl-0c239eb5-f88e-44ae-80e4-7ff2dd010256---213c98b8196585142f3018f0a6c31fde---57f182f8-175f-401a-ae5e-6bd4d577d25c","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"{}"}}]}}],"created":1764884186,"model_version":"1.0.0","created_at":"2025-12-04T21:36:26.818Z"}

                        id: 18
                        event: message
                        data: {"id":"chatcmpl-0c239eb5-f88e-44ae-80e4-7ff2dd010256---213c98b8196585142f3018f0a6c31fde---57f182f8-175f-401a-ae5e-6bd4d577d25c","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"{\\\"country\\\": \\\"\\\"}"}}]}}],"created":1764884186,"model_version":"1.0.0","created_at":"2025-12-04T21:36:26.828Z"}

                        id: 19
                        event: message
                        data: {"id":"chatcmpl-0c239eb5-f88e-44ae-80e4-7ff2dd010256---213c98b8196585142f3018f0a6c31fde---57f182f8-175f-401a-ae5e-6bd4d577d25c","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":1,"id":"IWoeRYrcI","type":"function","function":{"name":"get_current_time","arguments":""}}]}}],"created":1764884186,"model_version":"1.0.0","created_at":"2025-12-04T21:36:26.904Z"}

                        id: 20
                        event: message
                        data: {"id":"chatcmpl-0c239eb5-f88e-44ae-80e4-7ff2dd010256---213c98b8196585142f3018f0a6c31fde---57f182f8-175f-401a-ae5e-6bd4d577d25c","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":1,"function":{"name":"","arguments":"{\\\"country\\\": \\\"\\\"}"}}]}}],"created":1764884186,"model_version":"1.0.0","created_at":"2025-12-04T21:36:26.979Z"}

                        id: 21
                        event: message
                        data: {"id":"chatcmpl-0c239eb5-f88e-44ae-80e4-7ff2dd010256---213c98b8196585142f3018f0a6c31fde---57f182f8-175f-401a-ae5e-6bd4d577d25c","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":1,"function":{"name":"","arguments":"{\\\"country\\\": \\\"Germany\\\"}"}}]}}],"created":1764884186,"model_version":"1.0.0","created_at":"2025-12-04T21:36:26.990Z"}

                        id: 22
                        event: message
                        data: {"id":"chatcmpl-0c239eb5-f88e-44ae-80e4-7ff2dd010256---213c98b8196585142f3018f0a6c31fde---57f182f8-175f-401a-ae5e-6bd4d577d25c","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":1,"function":{"name":"","arguments":"{}"}}]}}],"created":1764884186,"model_version":"1.0.0","created_at":"2025-12-04T21:36:27.001Z"}

                        id: 23
                        event: message
                        data: {"id":"chatcmpl-0c239eb5-f88e-44ae-80e4-7ff2dd010256---213c98b8196585142f3018f0a6c31fde---57f182f8-175f-401a-ae5e-6bd4d577d25c","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":1,"function":{"name":"","arguments":"{}"}}]}}],"created":1764884186,"model_version":"1.0.0","created_at":"2025-12-04T21:36:27.012Z"}

                        id: 24
                        event: message
                        data: {"id":"chatcmpl-0c239eb5-f88e-44ae-80e4-7ff2dd010256---213c98b8196585142f3018f0a6c31fde---57f182f8-175f-401a-ae5e-6bd4d577d25c","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":"tool_calls","delta":{"tool_calls":[{"index":1,"function":{"name":"","arguments":"{\\\"country\\\": \\\"\\\"}"}}]}}],"created":1764884186,"model_version":"1.0.0","created_at":"2025-12-04T21:36:27.022Z"}

                        id: 25
                        event: message
                        data: {"id":"chatcmpl-0c239eb5-f88e-44ae-80e4-7ff2dd010256---213c98b8196585142f3018f0a6c31fde---57f182f8-175f-401a-ae5e-6bd4d577d25c","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[],"created":1764884186,"model_version":"1.0.0","created_at":"2025-12-04T21:36:27.022Z","usage":{"completion_tokens":50,"prompt_tokens":75,"total_tokens":125}}
                        """
                )));

        ToolInterceptor<ChatRequest> toolInterceptor = mock(ToolInterceptor.class);
        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));
        when(toolInterceptor.intercept(any(), any(CompletedToolCall.class)))
            .thenReturn(new CompletedToolCall("id_1", 0, ToolCall.of("1", "name_1", "{ \"test_1\": \"1\"}")))
            .thenReturn(new CompletedToolCall("id_2", 0, ToolCall.of("2", "name_2", "{ \"test_2\": \"2\"}")));

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("mistral-large-2512")
            .projectId("project-id")
            .logResponses(true)
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .toolInterceptor(toolInterceptor)
            .build();

        var tools = Tool.of("get_current_time", JsonSchema.object().property("country", JsonSchema.string()));
        StringBuilder stringBuilder = new StringBuilder();
        CompletableFuture<ChatResponse> result = new CompletableFuture<>();
        AtomicInteger completedToolCallCount = new AtomicInteger();
        chatService.chatStreaming(List.of(UserMessage.text("What time is it in Italy and Germany?")), List.of(tools), new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {
                stringBuilder.append(partialResponse);
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                result.complete((TextChatResponse) completeResponse);
            }

            @Override
            public void onError(Throwable error) {
                result.completeExceptionally(error);
            }

            @Override
            public void onCompleteToolCall(CompletedToolCall completeToolCall) {
                completedToolCallCount.incrementAndGet();
            }
        });

        var assistantMessage = assertDoesNotThrow(() -> result.get(3, TimeUnit.SECONDS)).toAssistantMessage();
        verify(toolInterceptor, times(2)).intercept(any(), any(CompletedToolCall.class));
        verify(toolInterceptor, times(0)).intercept(any());
        assertEquals("Saving to get the current time in Italy and Germany...", stringBuilder.toString());
        assertEquals("Saving to get the current time in Italy and Germany...", assistantMessage.content());
        assistantMessage.processTools(((toolName, toolArgs) -> {
            if (toolName.equals("name_1")) {
                assertEquals("1", toolArgs.get("test_1"));
            } else if (toolName.equals("name_2")) {
                assertEquals("2", toolArgs.get("test_2"));
            } else
                fail("Unexpected tool name: " + toolName);
            return toolArgs;
        }));
        assertEquals(2, completedToolCallCount.get());
    }

    @Test
    void should_invoke_tool_with_correct_arguments() {

        wireMock.stubFor(post("/ml/v1/text/chat?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withRequestBody(equalToJson(
                """
                    {
                      "model_id": "ibm/granite-4-h-small",
                      "model": "ibm/granite-4-h-small",
                      "project_id": "project-id",
                      "messages": [
                        {
                          "role": "user",
                          "content": [
                            {
                              "type": "text",
                              "text": "What time is it in Italy?"
                            }
                          ]
                        }
                      ],
                      "tools": [
                        {
                          "type": "function",
                          "function": {
                            "name": "get_current_time",
                            "parameters": {
                              "type": "object",
                              "properties": {
                                "country": { "type": "string" }
                              }
                            }
                          }
                        }
                      ],
                      "tool_choice_option" : "required",
                      "max_completion_tokens": 0
                    }
                    """))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody(
                    """
                        {
                                "id": "chatcmpl-3a7d590b3ec34f89a007f7f16c7c682b",
                                "object": "chat.completion",
                                "model_id": "ibm/granite-4-h-small",
                                "model": "ibm/granite-4-h-small",
                                "choices": [
                                    {
                                        "index": 0,
                                        "message": {
                                            "role": "assistant",
                                            "tool_calls": [
                                                {
                                                    "id": "chatcmpl-tool-ce5a84405758488fb88eab9d50e908d5",
                                                    "type": "function",
                                                    "function": {
                                                        "name": "get_current_time",
                                                        "arguments": "{\\n  \\\"country\\\": \\\"Italy\\\" \\n}"
                                                    }
                                                }
                                            ]
                                        },
                                        "finish_reason": "tool_calls"
                                    }
                                ],
                                "created": 1764688210,
                                "model_version": "4.0.0",
                                "created_at": "2025-12-02T15:10:11.178Z",
                                "usage": {
                                    "completion_tokens": 28,
                                    "prompt_tokens": 192,
                                    "total_tokens": 220
                                }
                        }""")));

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(10, 200)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"chatcmpl-a83f98dc7a834a4caf1b48af4392d666","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":""}}],"created":1764859084,"model_version":"4.0.0","created_at":"2025-12-04T14:38:04.974Z","system":{"warnings":[{"message":"The value of 'max_tokens' for this model was set to value 1024","id":"unspecified_max_token","additional_properties":{"limit":0,"new_value":1024,"parameter":"max_tokens","value":0}}]}}

                        id: 2
                        event: message
                        data: {"id":"chatcmpl-a83f98dc7a834a4caf1b48af4392d666","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"id":"chatcmpl-tool-31d4127a2a3149b6a5642178fc94950f","type":"function","function":{"name":"get_current_time","arguments":""}}]}}],"created":1764859084,"model_version":"4.0.0","created_at":"2025-12-04T14:38:05.171Z"}

                        id: 3
                        event: message
                        data: {"id":"chatcmpl-a83f98dc7a834a4caf1b48af4392d666","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"\\"{\\\\n  \\\\\\""}}]}}],"created":1764859084,"model_version":"4.0.0","created_at":"2025-12-04T14:38:05.408Z"}

                        id: 4
                        event: message
                        data: {"id":"chatcmpl-a83f98dc7a834a4caf1b48af4392d666","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"Italy"}}]}}],"created":1764859084,"model_version":"4.0.0","created_at":"2025-12-04T14:38:05.429Z"}

                        id: 5
                        event: message
                        data: {"id":"chatcmpl-a83f98dc7a834a4caf1b48af4392d666","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"\\\\\\"\\\\"}}]}}],"created":1764859084,"model_version":"4.0.0","created_at":"2025-12-04T14:38:05.451Z"}

                        id: 6
                        event: message
                        data: {"id":"chatcmpl-a83f98dc7a834a4caf1b48af4392d666","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"n"}}]}}],"created":1764859084,"model_version":"4.0.0","created_at":"2025-12-04T14:38:05.472Z"}

                        id: 7
                        event: message
                        data: {"id":"chatcmpl-a83f98dc7a834a4caf1b48af4392d666","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"}\\""}}]}}],"created":1764859084,"model_version":"4.0.0","created_at":"2025-12-04T14:38:05.494Z"}

                        id: 8
                        event: message
                        data: {"id":"chatcmpl-a83f98dc7a834a4caf1b48af4392d666","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":""}}]}}],"created":1764859084,"model_version":"4.0.0","created_at":"2025-12-04T14:38:05.516Z"}

                        id: 9
                        event: message
                        data: {"id":"chatcmpl-a83f98dc7a834a4caf1b48af4392d666","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":"tool_calls","delta":{"content":""}}],"created":1764859084,"model_version":"4.0.0","created_at":"2025-12-04T14:38:05.559Z"}

                        id: 10
                        event: message
                        data: {"id":"chatcmpl-a83f98dc7a834a4caf1b48af4392d666","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[],"created":1764859084,"model_version":"4.0.0","created_at":"2025-12-04T14:38:05.559Z","usage":{"completion_tokens":28,"prompt_tokens":192,"total_tokens":220}}
                        """)));

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));
        when(mockAuthenticator.token()).thenReturn("my-super-token");
        when(mockAuthenticator.scheme()).thenReturn("Bearer");

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("ibm/granite-4-h-small")
            .projectId("project-id")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .toolInterceptor((ctx, fc) -> {
                var chatRequest = ctx.request().toBuilder();
                var chatParameters = ctx.request().parameters().toBuilder();
                assertFalse(ctx.response().isPresent());
                assertNotNull(ctx.request());
                assertEquals(1, ctx.request().messages().size());
                assertEquals(1, ctx.request().tools().size());
                var newRequest = chatRequest.parameters(chatParameters.toolChoiceOption(ToolChoiceOption.REQUIRED).build()).build();
                return ctx.invoke(newRequest).toAssistantMessage().toolCalls().get(0).function();
            }).build();

        CompletableFuture<ChatResponse> result = new CompletableFuture<>();

        ChatRequest chatRequest = ChatRequest.builder()
            .messages(UserMessage.text("What time is it in Italy?"))
            .tools(Tool.of("get_current_time", JsonSchema.object().property("country", JsonSchema.string())))
            .parameters(ChatParameters.builder().maxCompletionTokens(0).build())
            .build();

        chatService.chatStreaming(chatRequest, new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {}

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                result.complete((TextChatResponse) completeResponse);
            }

            @Override
            public void onError(Throwable error) {
                error.printStackTrace();
                result.completeExceptionally(error);
            }
        });

        assertDoesNotThrow(() -> result.get())
            .toAssistantMessage()
            .processTools((toolName, toolArgs) -> {
                assertEquals("get_current_time", toolName);
                assertEquals("Italy", toolArgs.get("country"));
                return "";
            });
    }

    @Test
    void should_process_multiple_tool_calls_from_single_stream_chunk() {

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("token"));
        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer token"))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(2, 10)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"36e24c3f72494eac9a4f3b3930aeb757","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":""}}],"created":1765110996,"model_version":"1.0.0","created_at":"2025-12-07T12:36:36.262Z","system":{"warnings":[{"message":"This model is a Non-IBM Product governed by a third-party license that may impose use restrictions and other obligations. By using this model you agree to its terms as identified in the following URL.","id":"disclaimer_warning","more_info":"https://dataplatform.cloud.ibm.com/docs/content/wsj/analyze-data/fm-models.html?context=wx"},{"message":"The value of 'max_tokens' for this model was set to value 1024","id":"unspecified_max_token","additional_properties":{"limit":0,"new_value":1024,"parameter":"max_tokens","value":0}}]}}

                        id: 2
                        event: message
                        data: {"id":"36e24c3f72494eac9a4f3b3930aeb757","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":"tool_calls","delta":{"tool_calls":[{"index":0,"id":"oDvEIPEBZ","function":{"name":"get_current_time","arguments":"{\\"country\\": \\"Italy\\"}"}},{"index":1,"id":"qGJCEKIE6","function":{"name":"get_current_time","arguments":"{\\"country\\": \\"Germany\\"}"}}]}}],"created":1765110996,"model_version":"1.0.0","created_at":"2025-12-07T12:36:36.303Z","usage":{"completion_tokens":23,"prompt_tokens":76,"total_tokens":99}}
                        """)));

        var chatService = ChatService.builder()
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .modelId("mistral-large-2512")
            .projectId("project-id")
            .authenticator(mockAuthenticator)
            .build();

        CompletableFuture<ChatResponse> chatResponse = new CompletableFuture<>();
        AtomicInteger completedToolCallCount = new AtomicInteger();
        chatService.chatStreaming("Message", new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {}

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                chatResponse.complete(completeResponse);
            }

            @Override
            public void onCompleteToolCall(CompletedToolCall completeToolCall) {
                completedToolCallCount.incrementAndGet();
            }

            @Override
            public void onError(Throwable error) {}
        });

        AssistantMessage assistantMessage = assertDoesNotThrow(() -> chatResponse.get()).toAssistantMessage();
        AtomicInteger processedToolCallCount = new AtomicInteger();
        assistantMessage.processTools((toolName, toolArgs) -> {
            assertEquals(toolName, "get_current_time");
            assertTrue(toolArgs.contains("country"));
            processedToolCallCount.incrementAndGet();
            return "";
        });
        assertEquals(2, processedToolCallCount.get());
        assertEquals(2, completedToolCallCount.get());
    }

    @Test
    void should_handle_tool_calls_from_multiple_stream_chunks() {

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("token"));
        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer token"))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(3, 10)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"36e24c3f72494eac9a4f3b3930aeb757","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":""}}],"created":1765110996,"model_version":"1.0.0","created_at":"2025-12-07T12:36:36.262Z","system":{"warnings":[{"message":"This model is a Non-IBM Product governed by a third-party license that may impose use restrictions and other obligations. By using this model you agree to its terms as identified in the following URL.","id":"disclaimer_warning","more_info":"https://dataplatform.cloud.ibm.com/docs/content/wsj/analyze-data/fm-models.html?context=wx"},{"message":"The value of 'max_tokens' for this model was set to value 1024","id":"unspecified_max_token","additional_properties":{"limit":0,"new_value":1024,"parameter":"max_tokens","value":0}}]}}

                        id: 2
                        event: message
                        data: {"id":"36e24c3f72494eac9a4f3b3930aeb757","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"id":"oDvEIPEBZ","function":{"name":"get_current_time","arguments":"{\\"country\\": \\"Italy\\"}"}}]}}],"created":1765110996,"model_version":"1.0.0","created_at":"2025-12-07T12:36:36.303Z"}

                        id: 3
                        event: message
                        data: {"id":"36e24c3f72494eac9a4f3b3930aeb757","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":"tool_calls","delta":{"tool_calls":[{"index":1,"id":"ADvEIPEBZ","function":{"name":"get_current_time","arguments":"{\\"country\\": \\"Germany\\"}"}}]}}],"created":1765110996,"model_version":"1.0.0","created_at":"2025-12-07T12:36:36.303Z","usage":{"completion_tokens":23,"prompt_tokens":76,"total_tokens":99}}
                        """)));

        var chatService = ChatService.builder()
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .modelId("mistral-large-2512")
            .projectId("project-id")
            .authenticator(mockAuthenticator)
            .build();

        CompletableFuture<ChatResponse> future = new CompletableFuture<>();
        AtomicInteger completedToolCallCount = new AtomicInteger();
        chatService.chatStreaming("Message", new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {}

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                future.complete((TextChatResponse) completeResponse);
            }

            @Override
            public void onError(Throwable error) {}

            @Override
            public void onCompleteToolCall(CompletedToolCall completeToolCall) {
                completedToolCallCount.incrementAndGet();
            }
        });

        ChatResponse chatResponse = assertDoesNotThrow(() -> future.get());
        AssistantMessage assistantMessage = chatResponse.toAssistantMessage();
        AtomicInteger processedToolCallCount = new AtomicInteger();
        assistantMessage.processTools((toolName, toolArgs) -> {
            assertEquals(toolName, "get_current_time");
            assertTrue(toolArgs.contains("country"));
            processedToolCallCount.incrementAndGet();
            return "";
        });
        assertEquals(2, processedToolCallCount.get());
        assertEquals(2, completedToolCallCount.get());
        assertEquals("tool_calls", chatResponse.finishReason().value());
        assertEquals(23, chatResponse.usage().completionTokens());
        assertEquals(76, chatResponse.usage().promptTokens());
        assertEquals(99, chatResponse.usage().totalTokens());
    }

    @Test
    void should_deliver_complete_tool_calls_sequentially_when_a_callback_is_slow() {
        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("token"));
        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer token"))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(3, 10)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"36e24c3f72494eac9a4f3b3930aeb757","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":""}}],"created":1765110996,"model_version":"1.0.0","created_at":"2025-12-07T12:36:36.262Z","system":{"warnings":[{"message":"This model is a Non-IBM Product governed by a third-party license that may impose use restrictions and other obligations. By using this model you agree to its terms as identified in the following URL.","id":"disclaimer_warning","more_info":"https://dataplatform.cloud.ibm.com/docs/content/wsj/analyze-data/fm-models.html?context=wx"},{"message":"The value of 'max_tokens' for this model was set to value 1024","id":"unspecified_max_token","additional_properties":{"limit":0,"new_value":1024,"parameter":"max_tokens","value":0}}]}}

                        id: 2
                        event: message
                        data: {"id":"36e24c3f72494eac9a4f3b3930aeb757","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"id":"oDvEIPEBZ","function":{"name":"get_current_time","arguments":"{\\"country\\": \\"Italy\\"}"}}]}}],"created":1765110996,"model_version":"1.0.0","created_at":"2025-12-07T12:36:36.303Z"}

                        id: 3
                        event: message
                        data: {"id":"36e24c3f72494eac9a4f3b3930aeb757","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":"tool_calls","delta":{"tool_calls":[{"index":1,"id":"ADvEIPEBZ","function":{"name":"get_current_time","arguments":"{\\"country\\": \\"Germany\\"}"}}]}}],"created":1765110996,"model_version":"1.0.0","created_at":"2025-12-07T12:36:36.303Z","usage":{"completion_tokens":23,"prompt_tokens":76,"total_tokens":99}}
                        """)));

        var chatService = ChatService.builder()
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .modelId("mistral-large-2512")
            .projectId("project-id")
            .authenticator(mockAuthenticator)
            .build();

        List<ToolMessage> toolMessages = new ArrayList<>();
        CountDownLatch latch = new CountDownLatch(2);
        chatService.chatStreaming("Message", new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {}

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {}

            @Override
            public void onError(Throwable error) {}

            @Override
            public void onCompleteToolCall(CompletedToolCall completeToolCall) {
                var toolMessage = completeToolCall.processTool((toolName, toolArgs) -> {
                    String country = toolArgs.get("country");
                    if (country.equals("Italy"))
                        assertDoesNotThrow(() -> Thread.sleep(500));
                    return toolArgs.get("country");
                });
                toolMessages.add(toolMessage);
                latch.countDown();
            }
        });

        assertTrue(assertDoesNotThrow(() -> latch.await(5, TimeUnit.SECONDS)));
        assertEquals("Italy", toolMessages.get(0).content());
        assertEquals("Germany", toolMessages.get(1).content());
    }

    @Test
    void should_deliver_interleaved_tool_fragments_before_completing_the_calls() {

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("token"));
        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer token"))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(5, 20)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"36e24c3f72494eac9a4f3b3930aeb757","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":""}}],"created":1765110996,"model_version":"1.0.0","created_at":"2025-12-07T12:36:36.262Z"}

                        id: 2
                        event: message
                        data: {"id":"36e24c3f72494eac9a4f3b3930aeb757","choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"id":"oDvEIPEBZ","function":{"name":"get_current_time","arguments":""}},{"index":1,"id":"ADvEIPEBZ","function":{"name":"get_current_time","arguments":"{\\"country\\": "}}]}}]}

                        id: 3
                        event: message
                        data: {"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"function":{"arguments":"{\\"country\\": "}}]}}]}

                        id: 4
                        event: message
                        data: {"choices":[{"index":0,"delta":{"tool_calls":[{"index":1,"function":{"arguments":"\\"Germany\\"}"}}]}}]}

                        id: 5
                        event: message
                        data: {"choices":[{"index":0,"finish_reason":"tool_calls","delta":{"tool_calls":[{"index":0,"function":{"arguments":"\\"Italy\\"}"}}]}}]}
                        """)));

        var chatService = ChatService.builder()
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .modelId("mistral-large-2512")
            .projectId("project-id")
            .authenticator(mockAuthenticator)
            .build();

        List<String> events = Collections.synchronizedList(new ArrayList<String>());
        CompletableFuture<ChatResponse> future = new CompletableFuture<>();

        var response = chatService.chatStreaming("Message", new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {}

            @Override
            public void onPartialToolCall(PartialToolCall partialToolCall) {
                events.add("partial(%s)".formatted(partialToolCall.toolIndex()));
            }

            @Override
            public void onCompleteToolCall(CompletedToolCall completeToolCall) {
                events.add("complete(%s)".formatted(completeToolCall.toolCall().index()));
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                future.complete(completeResponse);
            }

            @Override
            public void onError(Throwable error) {
                future.completeExceptionally(error);
            }
        });

        var chatResponse = assertDoesNotThrow(() -> future.get(5, TimeUnit.SECONDS));
        assertEquals(chatResponse, assertDoesNotThrow(() -> response.get(5, TimeUnit.SECONDS)));

        assertEquals(List.of("partial(1)", "partial(0)", "partial(1)", "partial(0)", "complete(0)", "complete(1)"), events);

        var toolCalls = chatResponse.toAssistantMessage().toolCalls();
        assertEquals(2, toolCalls.size());
        assertEquals("{\"country\": \"Italy\"}", toolCalls.get(0).function().arguments());
        assertEquals("{\"country\": \"Germany\"}", toolCalls.get(1).function().arguments());
    }

    @Test
    void should_report_transport_error_only_once_on_mid_stream_failure() throws Exception {

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse().withFault(Fault.MALFORMED_RESPONSE_CHUNK)));

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("ibm/granite-3-3-8b-instruct")
            .projectId("63dc4cf1-252f-424b-b52d-5cdd9814987f")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .build();

        var errorCount = new AtomicInteger(0);

        var future = chatService.chatStreaming(List.of(UserMessage.text("hi")), new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {}

            @Override
            public void onError(Throwable error) {
                errorCount.incrementAndGet();
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                fail("onCompleteResponse must not be called on a transport failure");
            }
        });

        assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS));

        // Give a potential duplicate onError (dispatched asynchronously on the callback executor) time to arrive.
        Thread.sleep(500);
        assertEquals(1, errorCount.get(), "onError must be reported exactly once on a transport failure");
    }

    @Test
    void should_keep_callback_chain_alive_when_onError_handler_throws() throws Exception {

        // Stream: "C", a malformed chunk (triggers onError), then "iao". With failOnFirstError=false the stream keeps
        // going. The handler's onError throws on purpose: this must NOT poison the sequential callback chain, so the
        // later onPartialResponse("iao") and onCompleteResponse must still be delivered.
        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(4, 200)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"chatcmpl-1","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":""}}],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.541Z"}

                        id: 2
                        event: message
                        data: {"id":"chatcmpl-1","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"content":"C"}}],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.542Z"}

                        id: 3
                        event: message
                        data: {"id"}

                        id: 4
                        event: message
                        data: {"id":"chatcmpl-1","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":"stop","delta":{"content":"iao"}}],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.552Z"}
                        """)));

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("meta-llama/llama-4-maverick-17b-128e-instruct-fp8")
            .projectId("63dc4cf1-252f-424b-b52d-5cdd9814987f")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .build();

        var errorCount = new AtomicInteger(0);
        var content = new StringBuilder();
        var result = new CompletableFuture<String>();

        chatService.chatStreaming(List.of(UserMessage.text("Hello")), new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {
                content.append(partialResponse);
            }

            @Override
            public void onError(Throwable error) {
                errorCount.incrementAndGet();
                throw new RuntimeException("boom in onError");
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                result.complete(content.toString());
            }
        });

        var text = assertDoesNotThrow(() -> result.get(5, TimeUnit.SECONDS));
        assertEquals("Ciao", text);
        assertTrue(errorCount.get() >= 1);
    }

    @Test
    void should_invoke_on_error_during_interceptor_call() {
        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("token"));
        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(2, 10)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"36e24c3f72494eac9a4f3b3930aeb757","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":""}}],"created":1765110996,"model_version":"1.0.0","created_at":"2025-12-07T12:36:36.262Z","system":{"warnings":[{"message":"This model is a Non-IBM Product governed by a third-party license that may impose use restrictions and other obligations. By using this model you agree to its terms as identified in the following URL.","id":"disclaimer_warning","more_info":"https://dataplatform.cloud.ibm.com/docs/content/wsj/analyze-data/fm-models.html?context=wx"},{"message":"The value of 'max_tokens' for this model was set to value 1024","id":"unspecified_max_token","additional_properties":{"limit":0,"new_value":1024,"parameter":"max_tokens","value":0}}]}}

                        id: 2
                        event: message
                        data: {"id":"36e24c3f72494eac9a4f3b3930aeb757","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":"tool_calls","delta":{"tool_calls":[{"index":1,"id":"ADvEIPEBZ","function":{"name":"get_current_time","arguments":"{\\"country\\": \\"Germany\\"}"}}]}}],"created":1765110996,"model_version":"1.0.0","created_at":"2025-12-07T12:36:36.303Z","usage":{"completion_tokens":23,"prompt_tokens":76,"total_tokens":99}}
                        """)));

        var chatService = ChatService.builder()
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .modelId("mistral-large-2512")
            .projectId("project-id")
            .authenticator(mockAuthenticator)
            .toolInterceptor((ctx, fc) -> {
                throw new RuntimeException("Error");
            }).build();

        CompletableFuture<Void> future = new CompletableFuture<>();
        chatService.chatStreaming("Message", new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {}

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {}

            @Override
            public void onError(Throwable error) {
                future.completeExceptionally(error);
            }
        });

        var ex = assertThrows(ExecutionException.class, () -> future.get(3, TimeUnit.SECONDS));
        var runtimeException = assertInstanceOf(RuntimeException.class, ex.getCause());
        assertEquals("Error", runtimeException.getMessage());
    }

    @Test
    void should_stream_chat_response_and_process_thinking_and_tool_calls() {
        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("token"));
        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer token"))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(33, 10)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":""}}],"created":1765271581,"created_at":"2025-12-09T09:13:01.799Z","system":{"warnings":[{"message":"This model is a Non-IBM Product governed by a third-party license that may impose use restrictions and other obligations. By using this model you agree to its terms as identified in the following URL.","id":"disclaimer_warning","more_info":"https://dataplatform.cloud.ibm.com/docs/content/wsj/analyze-data/fm-models.html?context=wx"},{"message":"The value of 'max_tokens' for this model was set to value 1024","id":"unspecified_max_token","additional_properties":{"limit":0,"new_value":1024,"parameter":"max_tokens","value":0}}]}}

                        id: 2
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":""}}],"created":1765271581,"created_at":"2025-12-09T09:13:01.813Z"}

                        id: 3
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":"We"}}],"created":1765271581,"created_at":"2025-12-09T09:13:01.821Z"}

                        id: 4
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":" need"}}],"created":1765271581,"created_at":"2025-12-09T09:13:01.828Z"}

                        id: 5
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":" to"}}],"created":1765271581,"created_at":"2025-12-09T09:13:01.835Z"}

                        id: 6
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":" get"}}],"created":1765271581,"created_at":"2025-12-09T09:13:01.843Z"}

                        id: 7
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":" current"}}],"created":1765271581,"created_at":"2025-12-09T09:13:01.850Z"}

                        id: 8
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":" time"}}],"created":1765271581,"created_at":"2025-12-09T09:13:01.857Z"}

                        id: 9
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":" in"}}],"created":1765271581,"created_at":"2025-12-09T09:13:01.865Z"}

                        id: 10
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":" Italy"}}],"created":1765271581,"created_at":"2025-12-09T09:13:01.872Z"}

                        id: 11
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":"."}}],"created":1765271581,"created_at":"2025-12-09T09:13:01.880Z"}

                        id: 12
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":" Use"}}],"created":1765271581,"created_at":"2025-12-09T09:13:01.887Z"}

                        id: 13
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":" get"}}],"created":1765271581,"created_at":"2025-12-09T09:13:01.894Z"}

                        id: 14
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":"_current"}}],"created":1765271581,"created_at":"2025-12-09T09:13:01.901Z"}

                        id: 15
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":"_time"}}],"created":1765271581,"created_at":"2025-12-09T09:13:01.909Z"}

                        id: 16
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":" function"}}],"created":1765271581,"created_at":"2025-12-09T09:13:01.916Z"}

                        id: 17
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":" with"}}],"created":1765271581,"created_at":"2025-12-09T09:13:01.924Z"}

                        id: 18
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":" country"}}],"created":1765271581,"created_at":"2025-12-09T09:13:01.931Z"}

                        id: 19
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":" \\""}}],"created":1765271581,"created_at":"2025-12-09T09:13:01.938Z"}

                        id: 20
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":"Italy"}}],"created":1765271581,"created_at":"2025-12-09T09:13:01.946Z"}

                        id: 21
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":"\\"."}}],"created":1765271581,"created_at":"2025-12-09T09:13:01.953Z"}

                        id: 22
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"id":"chatcmpl-tool-779a7d337bba480a924b2966b6d8b484","type":"function","function":{"name":"get_current_time","arguments":""}}]}}],"created":1765271581,"created_at":"2025-12-09T09:13:02.070Z"}

                        id: 23
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"{\\n"}}]}}],"created":1765271581,"created_at":"2025-12-09T09:13:02.077Z"}

                        id: 24
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":" "}}]}}],"created":1765271581,"created_at":"2025-12-09T09:13:02.084Z"}

                        id: 25
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":" \\""}}]}}],"created":1765271581,"created_at":"2025-12-09T09:13:02.091Z"}

                        id: 26
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"country"}}]}}],"created":1765271581,"created_at":"2025-12-09T09:13:02.099Z"}

                        id: 27
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"\\":"}}]}}],"created":1765271581,"created_at":"2025-12-09T09:13:02.106Z"}

                        id: 28
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":" \\""}}]}}],"created":1765271581,"created_at":"2025-12-09T09:13:02.113Z"}

                        id: 29
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"Italy"}}]}}],"created":1765271581,"created_at":"2025-12-09T09:13:02.120Z"}

                        id: 30
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"\\"\\n"}}]}}],"created":1765271581,"created_at":"2025-12-09T09:13:02.128Z"}

                        id: 31
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"}"}}]}}],"created":1765271581,"created_at":"2025-12-09T09:13:02.135Z"}

                        id: 32
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":"tool_calls","delta":{}}],"created":1765271581,"created_at":"2025-12-09T09:13:02.142Z"}

                        id: 33
                        event: message
                        data: {"id":"chatcmpl-24749ba5a9c44b6d8db37bd794bdf128","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[],"created":1765271581,"created_at":"2025-12-09T09:13:02.142Z","usage":{"completion_tokens":48,"prompt_tokens":128,"total_tokens":176}}
                        """)));

        var chatService = ChatService.builder()
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .modelId("openai/gpt-oss-120b")
            .projectId("project-id")
            .authenticator(mockAuthenticator)
            .build();

        CompletableFuture<ChatResponse> future = new CompletableFuture<>();
        StringBuilder thinking = new StringBuilder();
        chatService.chatStreaming("Message", new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {}

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                future.complete((TextChatResponse) completeResponse);
            }

            @Override
            public void onError(Throwable error) {}

            @Override
            public void onPartialThinking(String partialThinking, PartialChatResponse partialChatResponse) {
                thinking.append(partialThinking);
            }
        });

        var chatResponse = assertDoesNotThrow(() -> future.get(3, TimeUnit.SECONDS));
        assertEquals("We need to get current time in Italy. Use get_current_time function with country \"Italy\".",
            chatResponse.toAssistantMessage().thinking());
        assertEquals("We need to get current time in Italy. Use get_current_time function with country \"Italy\".", thinking.toString());
        chatResponse.toAssistantMessage().processTools((toolName, toolArgs) -> {
            assertEquals("get_current_time", toolName);
            assertEquals("Italy", toolArgs.get("country"));
            return "10:23";
        });
    }

    @Test
    void should_stop_streaming_on_first_error() throws Exception {

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"chatcmpl-5d8c131decbb6978cba5df10267aa3ff","object":"chat.completion.chunk","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8", "model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":"C"}}],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.541Z","system":{"warnings":[{"message":"This model is a Non-IBM Product governed by a third-party license that may impose use restrictions and other obligations. By using this model you agree to its terms as identified in the following URL.","id":"disclaimer_warning","more_info":"https://dataplatform.cloud.ibm.com/docs/content/wsj/analyze-data/fm-models.html?context=wx"}]}}

                        id: 2
                        event: message
                        data: {"id":"chatcmpl-5d8c131decbb6978cba5df10267aa3ff","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"content":"i"}}],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.542Z"}

                        id: 3
                        event: message
                        data: {"id"}

                        id: 4
                        event: message
                        data: {"id":"chatcmpl-5d8c131decbb6978cba5df10267aa3ff","object":"chat.completion.chunk","model_id":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","model":"meta-llama/llama-4-maverick-17b-128e-instruct-fp8","choices":[{"index":0,"finish_reason":null,"delta":{"content":"ao"}}],"created":1749736055,"model_version":"4.0.0","created_at":"2025-06-12T13:47:35.552Z"}
                        """)));

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("meta-llama/llama-4-maverick-17b-128e-instruct-fp8")
            .projectId("63dc4cf1-252f-424b-b52d-5cdd9814987f")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .build();

        AtomicInteger onPartialResponse = new AtomicInteger();
        AtomicInteger onCompleteResponse = new AtomicInteger();
        AtomicInteger onError = new AtomicInteger();

        assertThrows(ExecutionException.class, () -> chatService.chatStreaming(List.of(UserMessage.text("Hello")), new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {
                onPartialResponse.incrementAndGet();
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                onCompleteResponse.incrementAndGet();
            }

            @Override
            public void onError(Throwable error) {
                onError.incrementAndGet();
            }

            @Override
            public boolean failOnFirstError() {
                return true;
            }
        }).get());

        assertEquals(2, onPartialResponse.get());
        assertEquals(0, onCompleteResponse.get());
        assertEquals(1, onError.get());
    }

    @Test
    @EnabledForJreRange(max = JRE.JAVA_20)
    void should_use_cached_thread_pool_for_interceptor() {

        wireMock.stubFor(post("/ml/v1/text/chat?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody(
                    """
                        {
                                "id": "chatcmpl-3a7d590b3ec34f89a007f7f16c7c682b",
                                "object": "chat.completion",
                                "model_id": "ibm/granite-4-h-small",
                                "model": "ibm/granite-4-h-small",
                                "choices": [
                                    {
                                        "index": 0,
                                        "message": {
                                            "role": "assistant",
                                            "tool_calls": [
                                                {
                                                    "id": "chatcmpl-tool-ce5a84405758488fb88eab9d50e908d5",
                                                    "type": "function",
                                                    "function": {
                                                        "name": "get_current_time",
                                                        "arguments": "{\\n  \\"country\\": \\"Italy\\" \\n}"
                                                    }
                                                }
                                            ]
                                        },
                                        "finish_reason": "tool_calls"
                                    }
                                ],
                                "created": 1764688210,
                                "model_version": "4.0.0",
                                "created_at": "2025-12-02T15:10:11.178Z",
                                "usage": {
                                    "completion_tokens": 28,
                                    "prompt_tokens": 192,
                                    "total_tokens": 220
                                }
                        }""")));

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(5, 5)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"chatcmpl-xyz","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":""}}]}

                        id: 2
                        event: message
                        data: {"id":"chatcmpl-xyz","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"id":"chatcmpl-tool-1","type":"function","function":{"name":"get_current_time","arguments":""}}]}}]}

                        id: 3
                        event: message
                        data: {"id":"chatcmpl-xyz","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"\\"{\\\\n  \\\\\\"country\\\\\\": \\\\\\"Italy\\\\\\"\\\\n}\\""}}]}}]}

                        id: 4
                        event: message
                        data: {"id":"chatcmpl-xyz","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":"tool_calls","delta":{"role":"assistant","content":"Done"}}]}

                        id: 5
                        event: close
                        data: {"id":"chatcmpl-cc34b5ea3120fa9e07b18c5125d66602","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[],"created":1749764735,"model_version":"3.3.0","created_at":"2025-06-12T21:45:35.565Z","usage":{"completion_tokens":49,"prompt_tokens":319,"total_tokens":368}}
                        """)));

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));


        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("ibm/granite-4-h-small")
            .projectId("project-id")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .toolInterceptor((ctx, fc) -> {
                assertTrue(Thread.currentThread().getName().startsWith("thread-"));
                return ctx.invoke(ctx.request()).toAssistantMessage().toolCalls().get(0).function();
            }).build();


        CompletableFuture<ChatResponse> result = new CompletableFuture<>();
        Set<String> collection = Collections.synchronizedSet(new LinkedHashSet<>());
        chatService.chatStreaming("message", new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {
                collection.add("onPartialResponse");
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                collection.add("onCompleteResponse");
                result.complete((TextChatResponse) completeResponse);
            }

            @Override
            public void onError(Throwable error) {
                result.completeExceptionally(error);
            }

            @Override
            public void onCompleteToolCall(CompletedToolCall completeToolCall) {
                completeToolCall.processTool((toolName, toolArgs) -> collection.add("onCompleteToolCall"));
            }
        });

        assertDoesNotThrow(() -> result.get(10, TimeUnit.SECONDS));
        Iterator<String> iterator = collection.iterator();
        assertEquals("onPartialResponse", iterator.next());
        assertEquals("onCompleteToolCall", iterator.next());
        assertEquals("onCompleteResponse", iterator.next());
    }

    @Test
    @EnabledForJreRange(min = JRE.JAVA_21)
    void should_use_virtual_thread_for_interceptor() {

        wireMock.stubFor(post("/ml/v1/text/chat?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody(
                    """
                        {
                                "id": "chatcmpl-3a7d590b3ec34f89a007f7f16c7c682b",
                                "object": "chat.completion",
                                "model_id": "ibm/granite-4-h-small",
                                "model": "ibm/granite-4-h-small",
                                "choices": [
                                    {
                                        "index": 0,
                                        "message": {
                                            "role": "assistant",
                                            "tool_calls": [
                                                {
                                                    "id": "chatcmpl-tool-ce5a84405758488fb88eab9d50e908d5",
                                                    "type": "function",
                                                    "function": {
                                                        "name": "get_current_time",
                                                        "arguments": "{\\n  \\"country\\": \\"Italy\\" \\n}"
                                                    }
                                                }
                                            ]
                                        },
                                        "finish_reason": "tool_calls"
                                    }
                                ],
                                "created": 1764688210,
                                "model_version": "4.0.0",
                                "created_at": "2025-12-02T15:10:11.178Z",
                                "usage": {
                                    "completion_tokens": 28,
                                    "prompt_tokens": 192,
                                    "total_tokens": 220
                                }
                        }""")));

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(5, 5)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"chatcmpl-xyz","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":""}}]}

                        id: 2
                        event: message
                        data: {"id":"chatcmpl-xyz","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"id":"chatcmpl-tool-1","type":"function","function":{"name":"get_current_time","arguments":""}}]}}]}

                        id: 3
                        event: message
                        data: {"id":"chatcmpl-xyz","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"\\"{\\\\n  \\\\\\"country\\\\\\": \\\\\\"Italy\\\\\\"\\\\n}\\""}}]}}]}

                        id: 4
                        event: message
                        data: {"id":"chatcmpl-xyz","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":"tool_calls","delta":{"role":"assistant","content":"Done"}}]}

                        id: 5
                        event: close
                        data: {"id":"chatcmpl-cc34b5ea3120fa9e07b18c5125d66602","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[],"created":1749764735,"model_version":"3.3.0","created_at":"2025-06-12T21:45:35.565Z","usage":{"completion_tokens":49,"prompt_tokens":319,"total_tokens":368}}
                        """)));

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("ibm/granite-4-h-small")
            .projectId("project-id")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .toolInterceptor((ctx, fc) -> {
                assertTrue(isVirtual());
                assertTrue(Thread.currentThread().getName().contains("virtual-thread-"));
                return ctx.invoke(ctx.request()).toAssistantMessage().toolCalls().get(0).function();
            }).build();


        CompletableFuture<ChatResponse> result = new CompletableFuture<>();
        Set<String> collection = Collections.synchronizedSet(new LinkedHashSet<>());
        chatService.chatStreaming("message", new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {
                collection.add("onPartialResponse");
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                collection.add("onCompleteResponse");
                result.complete((TextChatResponse) completeResponse);
            }

            @Override
            public void onError(Throwable error) {
                result.completeExceptionally(error);
            }

            @Override
            public void onCompleteToolCall(CompletedToolCall completeToolCall) {
                collection.add("onCompleteToolCall");
            }
        });

        assertDoesNotThrow(() -> result.get(10, TimeUnit.SECONDS));
        Iterator<String> iterator = collection.iterator();
        assertEquals("onPartialResponse", iterator.next());
        assertEquals("onCompleteToolCall", iterator.next());
        assertEquals("onCompleteResponse", iterator.next());
    }

    @Test
    @EnabledForJreRange(max = JRE.JAVA_20)
    void should_execute_callback_on_cached_thread_pool() {

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(5, 5)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {}

                        id: 2
                        event: message
                        data: {"id":"chatcmpl-xyz","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"id":"chatcmpl-tool-1","type":"function","function":{"name":"get_current_time","arguments":"{}"}}]}}]}

                        id: 3
                        event: message
                        data: {"id":"chatcmpl-xyz","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","reasoning_content":"Done"}}]}

                        id: 4
                        event: message
                        data: {"id":"chatcmpl-xyz","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":"Done"}}]}

                        id: 5
                        event: close
                        data: {"id":"chatcmpl-cc34b5ea3120fa9e07b18c5125d66602","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[],"created":1749764735,"model_version":"3.3.0","created_at":"2025-06-12T21:45:35.565Z","usage":{"completion_tokens":49,"prompt_tokens":319,"total_tokens":368}}
                        """)));

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("ibm/granite-4-h-small")
            .projectId("project-id")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .build();

        Map<String, String> threads = new ConcurrentHashMap<>();
        assertDoesNotThrow(() -> chatService.chatStreaming("message", new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {
                threads.put("onPartialResponse", Thread.currentThread().getName());
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                threads.put("onCompleteResponse", Thread.currentThread().getName());
            }

            @Override
            public void onError(Throwable error) {
                threads.put("onError", Thread.currentThread().getName());
            }

            @Override
            public void onCompleteToolCall(CompletedToolCall completeToolCall) {
                threads.put("onCompleteToolCall", Thread.currentThread().getName());
            }

            @Override
            public void onPartialThinking(String partialThinking, PartialChatResponse partialChatResponse) {
                threads.put("onPartialThinking", Thread.currentThread().getName());
            }

            @Override
            public void onPartialToolCall(PartialToolCall partialToolCall) {
                threads.put("onPartialToolCall", Thread.currentThread().getName());
            }
        }).get(5, TimeUnit.SECONDS));

        assertEquals(Set.of("onPartialResponse", "onPartialThinking", "onPartialToolCall", "onCompleteToolCall", "onCompleteResponse"),
            threads.keySet(), threads.toString());
        threads.forEach((callback, thread) -> assertTrue(thread.startsWith("thread-"), callback + " ran on " + thread));
    }

    @Test
    @EnabledForJreRange(min = JRE.JAVA_21)
    void should_execute_callback_on_virtual_threads() {

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(5, 5)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {}

                        id: 2
                        event: message
                        data: {"id":"chatcmpl-xyz","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"id":"chatcmpl-tool-1","type":"function","function":{"name":"get_current_time","arguments":"{}"}}]}}]}

                        id: 3
                        event: message
                        data: {"id":"chatcmpl-xyz","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","reasoning_content":"Done"}}]}

                        id: 4
                        event: message
                        data: {"id":"chatcmpl-xyz","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":"Done"}}]}

                        id: 5
                        event: close
                        data: {"id":"chatcmpl-cc34b5ea3120fa9e07b18c5125d66602","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[],"created":1749764735,"model_version":"3.3.0","created_at":"2025-06-12T21:45:35.565Z","usage":{"completion_tokens":49,"prompt_tokens":319,"total_tokens":368}}
                        """)));

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("ibm/granite-4-h-small")
            .projectId("project-id")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .build();

        Map<String, String> threads = new ConcurrentHashMap<>();
        assertDoesNotThrow(() -> chatService.chatStreaming("message", new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {
                threads.put("onPartialResponse", Thread.currentThread().getName());
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                threads.put("onCompleteResponse", Thread.currentThread().getName());
            }

            @Override
            public void onError(Throwable error) {
                threads.put("onError", Thread.currentThread().getName());
            }

            @Override
            public void onCompleteToolCall(CompletedToolCall completeToolCall) {
                threads.put("onCompleteToolCall", Thread.currentThread().getName());
            }

            @Override
            public void onPartialThinking(String partialThinking, PartialChatResponse partialChatResponse) {
                threads.put("onPartialThinking", Thread.currentThread().getName());
            }

            @Override
            public void onPartialToolCall(PartialToolCall partialToolCall) {
                threads.put("onPartialToolCall", Thread.currentThread().getName());
            }
        }).get(5, TimeUnit.SECONDS));

        assertEquals(Set.of("onPartialResponse", "onPartialThinking", "onPartialToolCall", "onCompleteToolCall", "onCompleteResponse"),
            threads.keySet(), threads.toString());
        threads.forEach((callback, thread) -> assertTrue(thread.startsWith("virtual-thread-"), callback + " ran on " + thread));
    }

    @Test
    void should_await_on_complete_response_before_returning() {

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(45, 5)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":""}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.137Z","system":{"warnings":[{"message":"This model is a Non-IBM Product governed by a third-party license that may impose use restrictions and other obligations. By using this model you agree to its terms as identified in the following URL.","id":"disclaimer_warning","more_info":"https://dataplatform.cloud.ibm.com/docs/content/wsj/analyze-data/fm-models.html?context=wx"}]}}

                        id: 2
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":""}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.148Z"}

                        id: 3
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":"We"}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.153Z"}

                        id: 4
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":" need"}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.158Z"}

                        id: 5
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":" to"}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.164Z"}

                        id: 6
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":" call"}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.169Z"}

                        id: 7
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":" function"}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.175Z"}

                        id: 8
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":" send"}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.180Z"}

                        id: 9
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":"_email"}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.186Z"}

                        id: 10
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":" with"}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.191Z"}

                        id: 11
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":" to"}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.197Z"}

                        id: 12
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":","}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.202Z"}

                        id: 13
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":" subject"}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.208Z"}

                        id: 14
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":","}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.213Z"}

                        id: 15
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":" body"}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.219Z"}

                        id: 16
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"reasoning_content":"."}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.224Z"}

                        id: 17
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"id":"chatcmpl-tool-be944f56dd4c42099a68c3ac4281d1ef","type":"function","function":{"name":"send_email","arguments":""}}]}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.306Z"}

                        id: 18
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"{\\n"}}]}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.312Z"}

                        id: 19
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":" "}}]}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.317Z"}

                        id: 20
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":" \\""}}]}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.323Z"}

                        id: 21
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"to"}}]}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.328Z"}

                        id: 22
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"\\":"}}]}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.334Z"}

                        id: 23
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":" \\""}}]}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.339Z"}

                        id: 24
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"a"}}]}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.345Z"}

                        id: 25
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"@"}}]}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.350Z"}

                        id: 26
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"a"}}]}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.356Z"}

                        id: 27
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":".it"}}]}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.361Z"}

                        id: 28
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"\\",\\n"}}]}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.367Z"}

                        id: 29
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":" "}}]}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.372Z"}

                        id: 30
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":" \\""}}]}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.378Z"}

                        id: 31
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"subject"}}]}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.383Z"}

                        id: 32
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"\\":"}}]}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.389Z"}

                        id: 33
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":" \\""}}]}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.394Z"}

                        id: 34
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"Greetings"}}]}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.400Z"}

                        id: 35
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"\\",\\n"}}]}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.405Z"}

                        id: 36
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":" "}}]}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.411Z"}

                        id: 37
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":" \\""}}]}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.416Z"}

                        id: 38
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"body"}}]}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.422Z"}

                        id: 39
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"\\":"}}]}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.427Z"}

                        id: 40
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":" \\""}}]}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.433Z"}

                        id: 41
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"Hello"}}]}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.438Z"}

                        id: 42
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"!\\"\\n"}}]}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.444Z"}

                        id: 43
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"function":{"name":"","arguments":"}"}}]}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.449Z"}

                        id: 44
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[{"index":0,"finish_reason":"tool_calls","delta":{}}],"created":1766067759,"created_at":"2025-12-18T14:22:39.455Z"}

                        id: 45
                        event: message
                        data: {"id":"chatcmpl-4007bf64e2e44bf89617a89990bf4ef2","object":"chat.completion.chunk","model_id":"openai/gpt-oss-120b","model":"openai/gpt-oss-120b","choices":[],"created":1766067759,"created_at":"2025-12-18T14:22:39.455Z","usage":{"completion_tokens":59,"prompt_tokens":140,"total_tokens":199}}
                        """)));

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("ibm/granite-4-h-small")
            .projectId("project-id")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .build();

        StringBuilder thinking = new StringBuilder();
        AtomicReference<ChatResponse> onCompleteResponse = new AtomicReference<>();
        AtomicReference<CompletedToolCall> onCompleteToolCall = new AtomicReference<>();
        chatService.chatStreaming("message", new ChatHandler() {

            @Override
            public boolean failOnFirstError() {
                return true;
            }

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {}

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                try {
                    Thread.sleep(300);
                    onCompleteResponse.set(completeResponse);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }

            @Override
            public void onCompleteToolCall(CompletedToolCall completeToolCall) {
                onCompleteToolCall.set(completeToolCall);
            }

            @Override
            public void onPartialThinking(String partialThinking, PartialChatResponse partialChatResponse) {
                thinking.append(partialThinking);
            }
        }).join();

        assertEquals("send_email", onCompleteToolCall.get().toolCall().function().name());
        assertEquals(Map.of("to", "a@a.it", "subject", "Greetings", "body", "Hello!"),
            Json.fromJson(onCompleteToolCall.get().toolCall().function().arguments(), Map.class));
        assertNotNull(thinking.toString());
        assertNotNull(onCompleteResponse.get());
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void should_complete_malformed_tool_call_only_after_interceptor_repairs_arguments(boolean repair) {

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("token"));

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"123","choices":[{"index":0,"delta":{"role":"assistant","tool_calls":[{"index":0,"id":"tool1","function":{"name":"get_time","arguments":"invalid json {"}}]}}]}

                        id: 2
                        event: message
                        data: {"id":"123","choices":[{"index":0,"finish_reason":"tool_calls","delta":{}}],"usage":{"total_tokens":10}}
                        """)));

        AtomicBoolean interceptorCaughtException = new AtomicBoolean(false);

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("model-id")
            .projectId("project-id")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .toolInterceptor((ctx, fc) -> {
                try {
                    Json.fromJson(fc.arguments(), Object.class);
                    return fc;
                } catch (Exception e) {
                    interceptorCaughtException.set(true);
                    return repair ? fc.withArguments("{}") : fc;
                }
            })
            .build();

        var mockChatHandler = mock(ChatHandler.class);
        when(mockChatHandler.failOnFirstError()).thenReturn(true);

        var response = chatService.chatStreaming("Hello", mockChatHandler).join();
        assertTrue(interceptorCaughtException.get());
        verify(mockChatHandler, never()).onError(any());
        verify(mockChatHandler).onCompleteResponse(response);
        if (repair) {
            verify(mockChatHandler).onCompleteToolCall(argThat(toolCall -> toolCall.toolCall().function().arguments().equals("{}")));
        } else {
            verify(mockChatHandler, never()).onCompleteToolCall(any());
        }
        assertEquals(FinishReason.TOOL_CALLS, response.finishReason());
        assertEquals(repair ? "{}" : "invalid json {", response.toAssistantMessage().toolCalls().get(0).function().arguments());
    }

    @Test
    void should_convert_multiple_choices_to_assistant_messages() throws Exception {

        var RESPONSE = new String(ClassLoader.getSystemResourceAsStream("chat_streaming_response_multiple_choices.txt").readAllBytes());
        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(81, 5)
                .withBody(RESPONSE)));

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("token"));

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("model-id")
            .projectId("project-id")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .build();

        Map<Integer, StringBuilder> partialResponses = new ConcurrentHashMap<>();
        Map<Integer, StringBuilder> partialThinkings = new ConcurrentHashMap<>();
        AtomicReference<ChatResponse> chatResponse = new AtomicReference<>();
        var assistantMessages =
            chatService.chatStreaming("What is the capital of Italy?", new ChatHandler() {

                @Override
                public void onCompleteResponse(ChatResponse completeResponse) {
                    chatResponse.set(completeResponse);
                }

                @Override
                public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {
                    partialResponses
                        .computeIfAbsent(partialChatResponse.index(), StringBuilder::new)
                        .append(partialResponse);
                }

                @Override
                public void onPartialThinking(String partialThinking, PartialChatResponse partialChatResponse) {
                    partialThinkings
                        .computeIfAbsent(partialChatResponse.index(), StringBuilder::new)
                        .append(partialThinking);
                }

            }).join().toAssistantMessages();

        assertEquals(2, assistantMessages.size());
        assertEquals("The capital of Italy is **Rome**.", assistantMessages.get(0).content());
        assertEquals(
            "User asks: \"What is the capitaly of italy?\" Should answer: capital of Italy is Rome. Also note typo, but answer accordingly.",
            assistantMessages.get(0).thinking()
        );
        assertFalse(assistantMessages.get(0).hasToolCalls());
        assertEquals("The capital of Italy is **Rome**.", assistantMessages.get(1).content());
        assertEquals(
            "User asks: \"What is the capitaly of italy?\" Probably typo for \"capital\". Answer: Rome. Provide friendly.",
            assistantMessages.get(1).thinking()
        );
        assertFalse(assistantMessages.get(1).hasToolCalls());

        assertEquals(2, partialResponses.size());
        assertEquals("The capital of Italy is **Rome**.", partialResponses.get(0).toString());
        assertEquals("The capital of Italy is **Rome**.", partialResponses.get(1).toString());
        assertEquals(2, partialThinkings.size());
        assertEquals(
            "User asks: \"What is the capitaly of italy?\" Should answer: capital of Italy is Rome. Also note typo, but answer accordingly.",
            partialThinkings.get(0).toString()
        );
        assertEquals(
            "User asks: \"What is the capitaly of italy?\" Probably typo for \"capital\". Answer: Rome. Provide friendly.",
            partialThinkings.get(1).toString()
        );

        assistantMessages = chatResponse.get().toAssistantMessages();
        assertEquals(2, assistantMessages.size());
        assertEquals("The capital of Italy is **Rome**.", assistantMessages.get(0).content());
        assertEquals(
            "User asks: \"What is the capitaly of italy?\" Should answer: capital of Italy is Rome. Also note typo, but answer accordingly.",
            assistantMessages.get(0).thinking()
        );
        assertFalse(assistantMessages.get(0).hasToolCalls());
        assertEquals("The capital of Italy is **Rome**.", assistantMessages.get(1).content());
        assertEquals(
            "User asks: \"What is the capitaly of italy?\" Probably typo for \"capital\". Answer: Rome. Provide friendly.",
            assistantMessages.get(1).thinking()
        );
        assertFalse(assistantMessages.get(1).hasToolCalls());
    }

    @Test
    void should_handle_multiple_choices_with_different_finish_reasons() throws Exception {

        var RESPONSE = new String(
            ClassLoader.getSystemResourceAsStream("chat_streaming_response_multiple_choices_different_finish_reasons.txt").readAllBytes());

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(33, 5)
                .withBody(RESPONSE)));

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("token"));

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("ibm/granite-3-8b-instruct")
            .projectId("project-id")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .build();

        Map<Integer, StringBuilder> partialResponses = new ConcurrentHashMap<>();
        AtomicReference<ChatResponse> chatResponse = new AtomicReference<>();
        var assistantMessages =
            chatService.chatStreaming("What is the weather in Paris?", new ChatHandler() {

                @Override
                public void onCompleteResponse(ChatResponse completeResponse) {
                    chatResponse.set(completeResponse);
                }

                @Override
                public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {
                    partialResponses
                        .computeIfAbsent(partialChatResponse.index(), StringBuilder::new)
                        .append(partialResponse);
                }

            }).join().toAssistantMessages();

        assertEquals(2, assistantMessages.size());

        assertEquals("The weather in Paris today is sunny with temperatures around 20°C.", assistantMessages.get(0).content());
        assertFalse(assistantMessages.get(0).hasToolCalls());

        assertEquals("A very long response that continues with many details about the weather conditions in Paris",
            assistantMessages.get(1).content());
        assertFalse(assistantMessages.get(1).hasToolCalls());

        assertEquals(2, partialResponses.size());
        assertEquals("The weather in Paris today is sunny with temperatures around 20°C.", partialResponses.get(0).toString());
        assertEquals("A very long response that continues with many details about the weather conditions in Paris",
            partialResponses.get(1).toString());

        var response = chatResponse.get();
        assertEquals(2, response.choices().size());
        assertEquals("stop", response.choices().get(0).finishReason());
        assertEquals("length", response.choices().get(1).finishReason());

        assertEquals(FinishReason.STOP, FinishReason.fromValue(response.choices().get(0).finishReason()));
        assertEquals(FinishReason.LENGTH, FinishReason.fromValue(response.choices().get(1).finishReason()));
    }

    @Test
    void should_manage_multiple_choices_with_empty_argument_tools() throws Exception {

        var RESPONSE =
            """
                id: 1
                event: message
                data: {"id":"chatcmpl-1584a62bbcb64b17abe5fe3f1411e8b6","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":""}}],"created":1766945485,"model_version":"4.0.0","created_at":"2025-12-28T18:11:25.185Z"}

                id: 2
                event: message
                data: {"id":"chatcmpl-1584a62bbcb64b17abe5fe3f1411e8b6","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":1,"finish_reason":null,"delta":{"role":"assistant","content":""}}],"created":1766945485,"model_version":"4.0.0","created_at":"2025-12-28T18:11:25.185Z"}

                id: 3
                event: message
                data: {"id":"chatcmpl-1584a62bbcb64b17abe5fe3f1411e8b6","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":1,"id":"chatcmpl-tool-f58ca21749e94e5fba09aadef9a9e9a0","type":"function","function":{"name":"get_current_time","arguments":""}}]}}],"created":1766945485,"model_version":"4.0.0","created_at":"2025-12-28T18:11:25.357Z"}

                id: 4
                event: message
                data: {"id":"chatcmpl-1584a62bbcb64b17abe5fe3f1411e8b6","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":"tool_calls","delta":{"content":""}}],"created":1766945485,"model_version":"4.0.0","created_at":"2025-12-28T18:11:25.489Z"}

                id: 5
                event: message
                data: {"id":"chatcmpl-1584a62bbcb64b17abe5fe3f1411e8b6","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":1,"finish_reason":"tool_calls","delta":{"tool_calls":[{"index":1,"id":"chatcmpl-tool-f58ca21749e94e5fba09aadef9a9e9a0","type":"function","function":{"name":"get_current_time","arguments":""}}]}}],"created":1766945485,"model_version":"4.0.0","created_at":"2025-12-28T18:11:25.357Z"}

                id: 6
                event: message
                data: {"id":"chatcmpl-1584a62bbcb64b17abe5fe3f1411e8b6","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[],"created":1766945485,"model_version":"4.0.0","created_at":"2025-12-28T18:11:25.489Z","usage":{"completion_tokens":34,"prompt_tokens":164,"total_tokens":198}}
                """;

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(6, 5)
                .withBody(RESPONSE)));

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("token"));

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("model-id")
            .projectId("project-id")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .build();


        var chatResponse = chatService.chatStreaming("What time is it?", (partialResponse) -> {}).join();
        var assistantMessages = chatResponse.toAssistantMessages();
        assistantMessages.forEach(assistantMessage -> {
            assertNull(assistantMessage.content());
            assertTrue(assistantMessage.hasToolCalls());
            assertEquals(1, assistantMessage.toolCalls().size());
            assertEquals("get_current_time", assistantMessage.toolCalls().get(0).function().name());
        });
    }

    @Test
    void should_manage_multiple_choices_with_tools() throws Exception {

        var RESPONSE =
            new String(ClassLoader.getSystemResourceAsStream("chat_streaming_response_multiple_choices_with_tools.txt").readAllBytes());

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(101, 5)
                .withBody(RESPONSE)));

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("token"));

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("model-id")
            .projectId("project-id")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .build();

        Map<Integer, StringBuilder> partialResponses = new ConcurrentHashMap<>();
        Map<Integer, StringBuilder> partialThinkings = new ConcurrentHashMap<>();
        Map<Integer, StringBuilder> partialToolCalls = new ConcurrentHashMap<>();
        Map<Integer, List<CompletedToolCall>> completeToolCalls = new ConcurrentHashMap<>();
        AtomicReference<ChatResponse> chatResponse = new AtomicReference<>();
        var assistantMessages =
            chatService.chatStreaming("What is the capital of Italy?", new ChatHandler() {

                @Override
                public void onCompleteResponse(ChatResponse completeResponse) {
                    chatResponse.set(completeResponse);
                }

                @Override
                public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {
                    partialResponses
                        .computeIfAbsent(partialChatResponse.index(), StringBuilder::new)
                        .append(partialResponse);
                }

                @Override
                public void onPartialThinking(String partialThinking, PartialChatResponse partialChatResponse) {
                    partialThinkings
                        .computeIfAbsent(partialChatResponse.index(), StringBuilder::new)
                        .append(partialThinking);
                }

                @Override
                public void onCompleteToolCall(CompletedToolCall completeToolCall) {
                    completeToolCalls
                        .computeIfAbsent(completeToolCall.index(), ArrayList::new)
                        .add(completeToolCall);
                }

                @Override
                public void onPartialToolCall(PartialToolCall partialToolCall) {
                    partialToolCalls
                        .computeIfAbsent(partialToolCall.index(), StringBuilder::new)
                        .append(partialToolCall.arguments());
                }

            }).join().toAssistantMessages();

        assertEquals(2, assistantMessages.size());
        assertEquals("The result of 2 + 2 is 4.", assistantMessages.get(0).content());
        assertEquals(
            "User wants to execute 2+2. Use sum function.",
            assistantMessages.get(0).thinking()
        );
        assertTrue(assistantMessages.get(0).hasToolCalls());
        assertEquals(1, assistantMessages.get(0).toolCalls().size());

        assertEquals("The result of 2 + 2 is 4.", assistantMessages.get(1).content());
        assertEquals(
            "We need to compute 2+2. Use sum function.",
            assistantMessages.get(1).thinking()
        );
        assertTrue(assistantMessages.get(1).hasToolCalls());
        assertEquals(1, assistantMessages.get(1).toolCalls().size());

        assertEquals(2, partialResponses.size());
        assertEquals("The result of 2 + 2 is 4.", partialResponses.get(0).toString());
        assertEquals("The result of 2 + 2 is 4.", partialResponses.get(1).toString());
        assertEquals(2, partialThinkings.size());
        assertEquals(
            "User wants to execute 2+2. Use sum function.",
            partialThinkings.get(0).toString()
        );
        assertEquals(
            "We need to compute 2+2. Use sum function.",
            partialThinkings.get(1).toString()
        );

        assistantMessages = chatResponse.get().toAssistantMessages();
        assertEquals(2, assistantMessages.size());
        assertEquals("The result of 2 + 2 is 4.", assistantMessages.get(0).content());
        assertEquals(
            "User wants to execute 2+2. Use sum function.",
            assistantMessages.get(0).thinking()
        );
        assertTrue(assistantMessages.get(0).hasToolCalls());
        assertEquals(1, assistantMessages.get(0).toolCalls().size());

        assertEquals("The result of 2 + 2 is 4.", assistantMessages.get(1).content());
        assertEquals(
            "We need to compute 2+2. Use sum function.",
            assistantMessages.get(1).thinking()
        );
        assertTrue(assistantMessages.get(1).hasToolCalls());
        assertEquals(1, assistantMessages.get(1).toolCalls().size());

        assertEquals(2, partialToolCalls.size());
        assertEquals(List.of(0, 1), partialToolCalls.keySet().stream().toList());
        assertEquals(
            prettyPrint("""
                    {
                      "first_number": 2,
                      "second_number": 2
                    }
                """),
            prettyPrint(partialToolCalls.get(0).toString())
        );
        assertEquals(
            prettyPrint("""
                    {
                      "first_number": 2,
                      "second_number": 2
                    }
                """),
            prettyPrint(partialToolCalls.get(1).toString())
        );

        assertEquals(2, completeToolCalls.size());
        assertEquals(List.of(0, 1), completeToolCalls.keySet().stream().toList());
    }

    @Test
    void should_apply_tool_interceptor_to_multiple_choices_streaming() throws Exception {

        var RESPONSE =
            new String(ClassLoader.getSystemResourceAsStream("chat_streaming_response_multiple_choices_with_tools.txt").readAllBytes());

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(101, 5)
                .withBody(RESPONSE)));

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));

        var interceptorCallCount = new AtomicInteger(0);
        var completedToolCalls = new ConcurrentHashMap<Integer, CompletedToolCall>();

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("openai/gpt-oss-120b")
            .projectId("project-id")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .toolInterceptor((ctx, fc) -> {
                interceptorCallCount.incrementAndGet();
                var modifiedArgs = fc.arguments().replace("2", "5");
                return fc.withArguments(modifiedArgs);
            })
            .build();


        CompletableFuture<ChatResponse> result = new CompletableFuture<>();
        chatService.chatStreaming("Calculate 2 + 2", new ChatHandler() {
            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {}

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                result.complete((TextChatResponse) completeResponse);
            }

            @Override
            public void onError(Throwable error) {
                result.completeExceptionally(error);
            }

            @Override
            public void onPartialToolCall(PartialToolCall partialToolCall) {}

            @Override
            public void onCompleteToolCall(CompletedToolCall completedToolCall) {
                completedToolCalls.put(completedToolCall.index(), completedToolCall);
            }
        });

        var chatResponse = result.join();
        assertEquals(2, interceptorCallCount.get());

        var assistantMessages = chatResponse.toAssistantMessages();
        assertEquals(2, assistantMessages.size());
        assistantMessages.forEach(assistantMessage -> {
            assertTrue(assistantMessage.hasToolCalls());
            assertEquals(1, assistantMessage.toolCalls().size());
            var toolCall = assistantMessage.toolCalls().get(0);
            assertTrue(toolCall.function().arguments().contains("5"));
            assertFalse(toolCall.function().arguments().contains("2"));
        });

        assertEquals(2, completedToolCalls.size());
        assertTrue(completedToolCalls.containsKey(0));
        assertTrue(completedToolCalls.containsKey(1));
        assertEquals(0, completedToolCalls.get(0).index());
        assertEquals(1, completedToolCalls.get(1).index());
        completedToolCalls.entrySet().forEach(completedToolCall -> {
            completedToolCall.getValue().processTool((toolName, toolArgs) -> {
                assertEquals("sum", toolName);
                var firstArgument = toolArgs.get("first_number");
                var secondArgument = toolArgs.get("second_number");
                assertEquals(5, firstArgument);
                assertEquals(5, secondArgument);
                return null;
            });
        });
    }

    @Test
    void should_handle_tool_calls_using_tool_registry() {

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("token"));
        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer token"))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(3, 10)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"36e24c3f72494eac9a4f3b3930aeb757","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":""}}],"created":1765110996,"model_version":"1.0.0","created_at":"2025-12-07T12:36:36.262Z","system":{"warnings":[{"message":"This model is a Non-IBM Product governed by a third-party license that may impose use restrictions and other obligations. By using this model you agree to its terms as identified in the following URL.","id":"disclaimer_warning","more_info":"https://dataplatform.cloud.ibm.com/docs/content/wsj/analyze-data/fm-models.html?context=wx"},{"message":"The value of 'max_tokens' for this model was set to value 1024","id":"unspecified_max_token","additional_properties":{"limit":0,"new_value":1024,"parameter":"max_tokens","value":0}}]}}

                        id: 2
                        event: message
                        data: {"id":"36e24c3f72494eac9a4f3b3930aeb757","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":null,"delta":{"tool_calls":[{"index":0,"id":"oDvEIPEBZ","function":{"name":"get_current_time","arguments":"{\\"country\\": \\"Italy\\"}"}}]}}],"created":1765110996,"model_version":"1.0.0","created_at":"2025-12-07T12:36:36.303Z"}

                        id: 3
                        event: message
                        data: {"id":"36e24c3f72494eac9a4f3b3930aeb757","object":"chat.completion.chunk","model_id":"mistral-large-2512","model":"mistral-large-2512","choices":[{"index":0,"finish_reason":"tool_calls","delta":{"tool_calls":[{"index":1,"id":"ADvEIPEBZ","function":{"name":"get_current_time","arguments":"{\\"country\\": \\"Germany\\"}"}}]}}],"created":1765110996,"model_version":"1.0.0","created_at":"2025-12-07T12:36:36.303Z","usage":{"completion_tokens":23,"prompt_tokens":76,"total_tokens":99}}
                        """)));

        AtomicInteger processedToolCallCount = new AtomicInteger();
        var tool = new ExecutableTool() {

            @Override
            public String name() {
                return "get_current_time";
            }

            @Override
            public Tool schema() {
                return Tool.of("get_current_time", JsonSchema.object().property("country", JsonSchema.string()));
            }

            @Override
            public String execute(ToolArguments args) {
                processedToolCallCount.incrementAndGet();
                return "";
            }

        };

        var toolRegistry = ToolRegistry.builder().register(tool).build();
        var chatService = ChatService.builder()
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .modelId("mistral-large-2512")
            .projectId("project-id")
            .authenticator(mockAuthenticator)
            .tools(tool)
            .build();

        CompletableFuture<ChatResponse> future = new CompletableFuture<>();
        AtomicInteger completedToolCallCount = new AtomicInteger();
        chatService.chatStreaming("Message", new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {}

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                future.complete((TextChatResponse) completeResponse);
            }

            @Override
            public void onError(Throwable error) {}

            @Override
            public void onCompleteToolCall(CompletedToolCall completeToolCall) {
                completedToolCallCount.incrementAndGet();
            }
        });

        ChatResponse chatResponse = assertDoesNotThrow(() -> future.get());
        AssistantMessage assistantMessage = chatResponse.toAssistantMessage();
        assistantMessage.processTools(toolRegistry);
        assertEquals(2, processedToolCallCount.get());
        assertEquals(2, completedToolCallCount.get());
        assertEquals("tool_calls", chatResponse.finishReason().value());
        assertEquals(23, chatResponse.usage().completionTokens());
        assertEquals(76, chatResponse.usage().promptTokens());
        assertEquals(99, chatResponse.usage().totalTokens());
    }

    @Test
    void should_complete_the_stream_when_the_model_declares_tool_calls_without_emitting_any() throws Exception {

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(3, 20)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"chatcmpl-13","object":"chat.completion.chunk","model_id":"meta-llama/llama-3-3-70b-instruct","model":"meta-llama/llama-3-3-70b-instruct","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":""}}],"created":1,"created_at":"2026-07-26T00:00:00.000Z"}

                        id: 2
                        event: message
                        data: {"id":"chatcmpl-13","object":"chat.completion.chunk","model_id":"meta-llama/llama-3-3-70b-instruct","model":"meta-llama/llama-3-3-70b-instruct","choices":[{"index":0,"finish_reason":"tool_calls","delta":{}}],"created":1,"created_at":"2026-07-26T00:00:00.001Z"}

                        id: 3
                        event: message
                        data: {"id":"chatcmpl-13","object":"chat.completion.chunk","model_id":"meta-llama/llama-3-3-70b-instruct","model":"meta-llama/llama-3-3-70b-instruct","choices":[],"created":1,"created_at":"2026-07-26T00:00:00.002Z","usage":{"completion_tokens":8,"prompt_tokens":243,"total_tokens":251}}
                        """)));

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("meta-llama/llama-3-3-70b-instruct")
            .projectId("63dc4cf1-252f-424b-b52d-5cdd9814987f")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .build();

        var parameters = ChatParameters.builder()
            .responseAsJsonSchema("weather", Map.of("type", "object"), true)
            .build();

        var tools = List.of(Tool.of("getWeather", JsonSchema.object().property("city", JsonSchema.string())));

        var errorCount = new AtomicInteger(0);
        var completeToolCallCount = new AtomicInteger(0);

        var future = chatService.chatStreaming(List.of(UserMessage.text("What is the weather in Munich?")), parameters, tools, new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {}

            @Override
            public void onCompleteToolCall(CompletedToolCall completeToolCall) {
                completeToolCallCount.incrementAndGet();
            }

            @Override
            public void onError(Throwable error) {
                errorCount.incrementAndGet();
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {}
        });

        var chatResponse = assertDoesNotThrow(() -> future.get(5, TimeUnit.SECONDS));

        Thread.sleep(500);
        assertEquals(0, errorCount.get(), "the missing tool call is not a streaming error");
        assertEquals(0, completeToolCallCount.get(), "there is no tool call to complete");

        assertEquals("tool_calls", chatResponse.finishReason().value());
        assertEquals(251, chatResponse.usage().totalTokens());
        assertNull(chatResponse.choices().get(0).message().content());
        assertNull(chatResponse.choices().get(0).message().toolCalls());

        var ex = assertThrows(EmptyChatResponseException.class, chatResponse::toAssistantMessage);
        assertEquals(FinishReason.TOOL_CALLS, ex.finishReason());
        assertEquals(0, ex.index());
    }

    @Test
    void should_fail_the_stream_when_the_input_is_blocked_by_the_moderation_system() throws Exception {

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"089c113655af4032ba63b2676806197d","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null}],"created":1786783200,"model_version":"4.0.0","created_at":"2026-08-15T08:40:00.656Z","usage":{"prompt_tokens":9},"system":{"warnings":[{"message":"Unsuitable input detected. Please check the detected entities on your input and try again with the unsuitable input removed.","id":"UNSUITABLE_INPUT"}]},"moderations":{"pii":[{"score":0.8,"input":true,"position":{"start":19,"end":29},"entity":"PhoneNumber","word":"3334523123"}]},"detections":{"input":[{"choice_index":0,"results":[{"detector_id":"en_syntax_rbr_pii","detection_type":"pii","detection":"PhoneNumber","score":0.8,"text":"3334523123","start":19,"end":29}]}]}}
                        """)));

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("ibm/granite-4-h-small")
            .projectId("63dc4cf1-252f-424b-b52d-5cdd9814987f")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .build();

        var mockChatHandler = mock(ChatHandler.class);
        var latch = new CountDownLatch(1);
        var reportedError = new AtomicReference<Throwable>();

        doAnswer(invocation -> {
            reportedError.set(invocation.getArgument(0));
            latch.countDown();
            return null;
        }).when(mockChatHandler).onError(any());

        var future = chatService.chatStreaming(List.of(UserMessage.text("My phone number is 3334523123")), mockChatHandler);

        var ex = assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS));
        var moderationException = assertInstanceOf(ModerationException.class, ex.getCause());

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertEquals(moderationException, reportedError.get());

        var pii = moderationException.moderations().get("pii");
        assertEquals(1, pii.size());
        assertEquals("PhoneNumber", pii.get(0).entity());
        assertEquals("3334523123", pii.get(0).word());
        assertTrue(pii.get(0).input());
        assertEquals(19, pii.get(0).position().start());
        assertEquals(29, pii.get(0).position().end());

        verify(mockChatHandler, never()).onCompleteResponse(any());
        verify(mockChatHandler, never()).onPartialResponse(anyString(), any());
    }

    @Test
    void should_complete_the_stream_when_the_moderation_system_reports_the_output_without_blocking_it() throws Exception {

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(4, 20)
                .withBody(
                    """
                        id: 1
                        event: message
                        data: {"id":"chatcmpl-14","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"role":"assistant","content":""}}],"created":1786783200,"created_at":"2026-08-15T08:40:00.656Z"}

                        id: 2
                        event: message
                        data: {"id":"chatcmpl-14","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":null,"delta":{"content":"Call 3334523123"}}],"created":1786783200,"created_at":"2026-08-15T08:40:00.657Z"}

                        id: 3
                        event: message
                        data: {"id":"chatcmpl-14","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[{"index":0,"finish_reason":"stop","delta":{}}],"created":1786783200,"created_at":"2026-08-15T08:40:00.658Z","moderations":{"pii":[{"score":0.8,"input":false,"position":{"start":5,"end":15},"entity":"PhoneNumber","word":"3334523123"}]},"detections":{"output":[{"choice_index":0,"results":[{"detector_id":"en_syntax_rbr_pii","detection_type":"pii","detection":"PhoneNumber","score":0.8,"text":"3334523123","start":5,"end":15}]}]}}

                        id: 4
                        event: message
                        data: {"id":"chatcmpl-14","object":"chat.completion.chunk","model_id":"ibm/granite-4-h-small","model":"ibm/granite-4-h-small","choices":[],"created":1786783200,"created_at":"2026-08-15T08:40:00.659Z","usage":{"completion_tokens":5,"prompt_tokens":9,"total_tokens":14}}
                        """)));

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("ibm/granite-4-h-small")
            .projectId("63dc4cf1-252f-424b-b52d-5cdd9814987f")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .build();

        var mockChatHandler = mock(ChatHandler.class);
        var latch = new CountDownLatch(1);

        doAnswer(invocation -> {
            latch.countDown();
            return null;
        }).when(mockChatHandler).onCompleteResponse(any());

        var future = chatService.chatStreaming(List.of(UserMessage.text("Which number should I call?")), mockChatHandler);
        var chatResponse = assertDoesNotThrow(() -> future.get(5, TimeUnit.SECONDS));

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        verify(mockChatHandler, never()).onError(any());
        verify(mockChatHandler).onCompleteResponse(chatResponse);

        var textChatResponse = assertInstanceOf(TextChatResponse.class, chatResponse);
        assertFalse(textChatResponse.isBlockedByModeration());
        assertEquals(1, textChatResponse.moderations().get("pii").size());
        assertFalse(textChatResponse.moderations().get("pii").get(0).input());
        assertEquals("Call 3334523123", assertDoesNotThrow(chatResponse::toAssistantMessage).content());
    }

    @Test
    void should_apply_message_interceptor_across_token_boundaries_in_streaming() {

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(5, 200)
                .withBody(SPLIT_WORD_STREAMING_RESPONSE)));

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));

        var intercepted = new AtomicReference<String>();
        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("ibm/granite-4-h-small")
            .projectId("project-id")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .messageInterceptor((ctx, message) -> {
                intercepted.set(message);
                return message.replace("Hello world", "Ciao mondo");
            })
            .build();

        List<String> partialResponses = new ArrayList<>();
        CompletableFuture<ChatResponse> delivered = new CompletableFuture<>();
        var future = chatService.chatStreaming("Hi", new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {
                partialResponses.add(partialResponse);
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                delivered.complete(completeResponse);
            }

            @Override
            public void onError(Throwable error) {
                delivered.completeExceptionally(error);
            }
        });

        var returnedResponse = assertDoesNotThrow(() -> future.get(3, TimeUnit.SECONDS));
        var completeResponse = assertDoesNotThrow(() -> delivered.get(3, TimeUnit.SECONDS));

        assertEquals("Hello world!", intercepted.get());
        assertEquals("Ciao mondo!", completeResponse.toAssistantMessage().content());
        assertEquals("Ciao mondo!", returnedResponse.toAssistantMessage().content());
        assertEquals(List.of("Hello", " wor", "ld!"), partialResponses);
    }

    @Test
    void should_apply_message_interceptor_to_streaming_message_with_extraction_tags() throws Exception {

        String BODY = new String(ClassLoader.getSystemResourceAsStream("granite_thinking_streaming_response.txt").readAllBytes());

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(159, 200)
                .withBody(BODY)));

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));

        var intercepted = new AtomicReference<String>();
        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("ibm/granite-3-3-8b-instruct")
            .projectId("project-id")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .messageInterceptor((ctx, message) -> {
                intercepted.set(message);
                return message.replace("Ciao", "Salve");
            })
            .build();

        var chatRequest = ChatRequest.builder()
            .messages(UserMessage.text("Translate \"Hello\" in Italian"))
            .thinking(ExtractionTags.of(new Think("<think>", "</think>"), new Response("<response>", "</response>")))
            .build();

        var partialResponses = new StringBuilder();
        CompletableFuture<ChatResponse> result = new CompletableFuture<>();
        chatService.chatStreaming(chatRequest, new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {
                partialResponses.append(partialResponse);
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                result.complete(completeResponse);
            }

            @Override
            public void onError(Throwable error) {
                result.completeExceptionally(error);
            }

            @Override
            public void onPartialThinking(String partialThinking, PartialChatResponse partialChatResponse) {}
        });

        var chatResponse = assertDoesNotThrow(() -> result.get(3, TimeUnit.SECONDS));
        var assistantMessage = chatResponse.toAssistantMessage();

        assertTrue(intercepted.get().contains("<think>") && intercepted.get().contains("</think>"));
        assertTrue(intercepted.get().contains("<response>") && intercepted.get().contains("</response>"));
        assertFalse(assistantMessage.content().contains("Ciao"));
        assertTrue(assistantMessage.content().contains("**Salve**"));
        assertFalse(assistantMessage.thinking().contains("Ciao"));
        assertTrue(assistantMessage.thinking().contains("\"Salve\""));
        assertTrue(partialResponses.toString().contains("**Ciao**"));
    }

    @Test
    void should_apply_partial_response_interceptor_in_streaming() {

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(5, 200)
                .withBody(SPLIT_WORD_STREAMING_RESPONSE)));

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));

        var responseSeenByInterceptor = new AtomicBoolean(false);
        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("ibm/granite-4-h-small")
            .projectId("project-id")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .partialResponseInterceptor((ctx, partialResponse) -> {
                if (ctx.response().isPresent())
                    responseSeenByInterceptor.set(true);
                return partialResponse.toUpperCase();
            })
            .build();

        List<String> partialResponses = new ArrayList<>();
        CompletableFuture<ChatResponse> delivered = new CompletableFuture<>();
        var future = chatService.chatStreaming("Hi", new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {
                partialResponses.add(partialResponse);
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                delivered.complete(completeResponse);
            }

            @Override
            public void onError(Throwable error) {
                delivered.completeExceptionally(error);
            }
        });

        var returnedResponse = assertDoesNotThrow(() -> future.get(3, TimeUnit.SECONDS));
        var completeResponse = assertDoesNotThrow(() -> delivered.get(3, TimeUnit.SECONDS));

        assertEquals(List.of("HELLO", " WOR", "LD!"), partialResponses);
        assertEquals("Hello world!", completeResponse.toAssistantMessage().content());
        assertEquals("Hello world!", returnedResponse.toAssistantMessage().content());
        assertFalse(responseSeenByInterceptor.get());
    }

    @Test
    void should_report_streaming_interceptor_failures_and_keep_the_original_values() {

        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withChunkedDribbleDelay(5, 200)
                .withBody(SPLIT_WORD_STREAMING_RESPONSE)));

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));

        var chatService = ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("ibm/granite-4-h-small")
            .projectId("project-id")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .messageInterceptor((ctx, message) -> {
                throw new IllegalStateException("message boom");
            })
            .partialResponseInterceptor((ctx, partialResponse) -> {
                throw new IllegalStateException("partial boom");
            })
            .build();

        List<String> partialResponses = Collections.synchronizedList(new ArrayList<>());
        List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());
        CompletableFuture<ChatResponse> delivered = new CompletableFuture<>();
        var future = chatService.chatStreaming("Hi", new ChatHandler() {

            @Override
            public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {
                partialResponses.add(partialResponse);
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                delivered.complete(completeResponse);
            }

            @Override
            public void onError(Throwable error) {
                errors.add(error);
            }
        });

        var returnedResponse = assertDoesNotThrow(() -> future.get(3, TimeUnit.SECONDS));
        var completeResponse = assertDoesNotThrow(() -> delivered.get(3, TimeUnit.SECONDS));

        assertEquals(List.of("Hello", " wor", "ld!"), partialResponses);
        assertEquals("Hello world!", completeResponse.toAssistantMessage().content());
        assertEquals("Hello world!", returnedResponse.toAssistantMessage().content());

        var messages = errors.stream().map(Throwable::getMessage).collect(Collectors.toList());
        assertEquals(4, messages.size());
        assertEquals(3, Collections.frequency(messages, "partial boom"));
        assertEquals(1, Collections.frequency(messages, "message boom"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void should_apply_streaming_defaults_and_complete_when_error_callback_throws() {
        when(mockAuthenticator.tokenAsync()).thenReturn(CompletableFuture.completedFuture("token"));
        var failure = new IllegalStateException("transport failed");
        when(mockSecureHttpClient.sendAsync(mockHttpRequest.capture(), any(BodyHandler.class)))
            .thenReturn(CompletableFuture.failedFuture(failure));

        withWatsonxServiceMock(() -> {
            var service = defaultRequestServiceBuilder().tools(Tool.of("time"))
                .parameters(ChatParameters.builder().transactionId("default-transaction").build()).build();
            var errors = new AtomicInteger();
            var future = service.chatStreaming(ChatRequest.builder().messages(UserMessage.text("Hello")).build(), new ChatHandler() {
                @Override
                public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {}

                @Override
                public void onError(Throwable error) {
                    errors.incrementAndGet();
                    throw new IllegalStateException("callback failed");
                }
            });

            var error = assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS));
            assertSame(failure, error.getCause());
            assertEquals(1, errors.get());
            var body = Json.fromJson(bodyPublisherToString(mockHttpRequest), Map.class);
            assertEquals(1, ((List<?>) body.get("tools")).size());
            assertEquals("default-transaction", mockHttpRequest.getValue().headers().firstValue(TRANSACTION_ID_HEADER).orElseThrow());
        });
    }

    private ChatService.Builder defaultRequestServiceBuilder() {
        return ChatService.builder().baseUrl(CloudRegion.DALLAS).authenticator(mockAuthenticator).projectId("project").modelId("model");
    }

    private ChatService structuredSseErrorService() {
        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("token"));
        wireMock.stubFor(post("/ml/v1/text/chat_stream?version=%s".formatted(API_VERSION))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "text/event-stream")
                .withBody("""
                    event: message
                    data: {"choices":[{"index":0,"delta":{"role":"assistant","content":"Partial answer"},"finish_reason":null}]}

                    event: error
                    data: {"errors":[{"code":"downstream_request_failed","message":"context deadline exceeded"}],"status_code":500}

                    """)));
        return ChatService.builder()
            .authenticator(mockAuthenticator)
            .modelId("ibm/granite-4-h-small")
            .projectId("project-id")
            .baseUrl(URI.create("http://localhost:%s".formatted(wireMock.getPort())))
            .build();
    }

    private void assertStructuredSseError(Throwable failure) {
        var error = assertInstanceOf(WatsonxException.class, failure);
        assertEquals(500, error.statusCode());
        var details = error.details().orElseThrow();
        assertEquals(500, details.statusCode());
        assertEquals(1, details.errors().size());
        assertTrue(details.errors().get(0).is(WatsonxError.Code.DOWNSTREAM_REQUEST_FAILED));
        assertEquals("context deadline exceeded", details.errors().get(0).message());
    }
}
