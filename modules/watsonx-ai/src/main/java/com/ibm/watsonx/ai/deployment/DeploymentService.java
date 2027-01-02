/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.deployment;

import static com.ibm.watsonx.ai.core.internal.Utils.getOrDefault;
import static java.util.Objects.isNull;
import static java.util.Objects.nonNull;
import static java.util.Objects.requireNonNull;
import static java.util.Objects.requireNonNullElse;
import static java.util.Optional.ofNullable;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.ibm.watsonx.ai.WatsonxService;
import com.ibm.watsonx.ai.chat.ChatClientContext;
import com.ibm.watsonx.ai.chat.ChatHandler;
import com.ibm.watsonx.ai.chat.ChatProvider;
import com.ibm.watsonx.ai.chat.ChatResponse;
import com.ibm.watsonx.ai.chat.ExecutableTool;
import com.ibm.watsonx.ai.chat.TextChatResponse;
import com.ibm.watsonx.ai.chat.interceptor.InterceptorContext;
import com.ibm.watsonx.ai.chat.interceptor.MessageInterceptor;
import com.ibm.watsonx.ai.chat.interceptor.PartialResponseInterceptor;
import com.ibm.watsonx.ai.chat.interceptor.ToolInterceptor;
import com.ibm.watsonx.ai.chat.internal.ChatUtility;
import com.ibm.watsonx.ai.chat.internal.ConsumerChatHandler;
import com.ibm.watsonx.ai.chat.model.ChatMessage;
import com.ibm.watsonx.ai.chat.model.ChatParameters;
import com.ibm.watsonx.ai.chat.model.ControlMessage;
import com.ibm.watsonx.ai.chat.model.DeveloperMessage;
import com.ibm.watsonx.ai.chat.model.TextChatRequest;
import com.ibm.watsonx.ai.chat.model.Tool;
import com.ibm.watsonx.ai.chat.model.UserMessage;
import com.ibm.watsonx.ai.core.auth.Authenticator;
import com.ibm.watsonx.ai.textgeneration.TextGenerationHandler;
import com.ibm.watsonx.ai.textgeneration.TextGenerationParameters;
import com.ibm.watsonx.ai.textgeneration.TextGenerationProvider;
import com.ibm.watsonx.ai.textgeneration.TextGenerationRequest;
import com.ibm.watsonx.ai.textgeneration.TextGenerationResponse;
import com.ibm.watsonx.ai.textgeneration.TextRequest;
import com.ibm.watsonx.ai.timeseries.ForecastRequest;
import com.ibm.watsonx.ai.timeseries.ForecastRequest.Parameters;
import com.ibm.watsonx.ai.timeseries.ForecastResponse;
import com.ibm.watsonx.ai.timeseries.TimeSeriesProvider;
import com.ibm.watsonx.ai.timeseries.TimeSeriesRequest;

/**
 * Service class to interact with IBM watsonx.ai Deployment APIs.
 * <p>
 * <b>Example usage:</b>
 *
 * <pre>{@code
 * DeploymentService deploymentService = DeploymentService.builder()
 *     .baseUrl("https://...")  // or use CloudRegion
 *     .apiKey("my-api-key")    // creates an IBM Cloud Authenticator
 *     .build();
 * }</pre>
 *
 * To use a custom authentication mechanism, configure it explicitly with {@code authenticator(Authenticator)}.
 *
 * @see Authenticator
 */
public class DeploymentService extends WatsonxService
    implements ChatProvider<DeploymentChatRequest, TextChatResponse>, TextGenerationProvider, TimeSeriesProvider {
    private static final Logger logger = LoggerFactory.getLogger(DeploymentService.class);
    private final DeploymentRestClient client;
    private final MessageInterceptor<DeploymentChatRequest> messageInterceptor;
    private final PartialResponseInterceptor<DeploymentChatRequest> partialResponseInterceptor;
    private final ToolInterceptor<DeploymentChatRequest> toolInterceptor;
    private final ChatProvider<DeploymentChatRequest, TextChatResponse> chatProvider;
    private final ChatParameters defaultParameters;
    private final List<Tool> defaultTools;

    private DeploymentService(Builder builder) {
        super(builder);
        requireNonNull(builder.authenticator(), "authenticator cannot be null");
        messageInterceptor = builder.messageInterceptor;
        partialResponseInterceptor = builder.partialResponseInterceptor;
        toolInterceptor = builder.toolInterceptor;
        defaultTools = isNull(builder.defaultTools) ? null : List.copyOf(builder.defaultTools);
        defaultParameters = requireNonNullElse(builder.defaultParameters, ChatParameters.builder().build());

        client = DeploymentRestClient.builder()
            .baseUrl(baseUrl)
            .platformUrl(builder.platformUrl)
            .version(version)
            .logRequests(logRequests)
            .logResponses(logResponses)
            .requestLogger(requestLogger, requestLogLevel)
            .responseLogger(responseLogger, responseLogLevel)
            .timeout(timeout)
            .authenticator(builder.authenticator())
            .httpClient(httpClient)
            .verifySsl(verifySsl)
            .build();

        chatProvider = nonNull(messageInterceptor) || nonNull(partialResponseInterceptor) || nonNull(toolInterceptor)
            ? builder.copyWithoutInterceptors().parameters(defaultParameters).build()
            : null;
    }

    /**
     * Retrieves deployment details with the specified parameters.
     *
     * @param parameters the {@link FindByIdRequest} specifying a different deployment, project or space ID, and other options
     * @return the {@link DeploymentResource} with the retrieved deployment details
     */
    public DeploymentResource findById(FindByIdRequest parameters) {
        requireNonNull(parameters, "FindByIdRequest cannot be null");
        requireNonNull(parameters.deploymentId(), "deploymentId must be provided");

        if (isNull(parameters.projectId()) && isNull(parameters.spaceId()))
            throw new IllegalArgumentException("Either projectId or spaceId must be provided");

        return client.findById(parameters);
    }

    /**
     * Validates supplied variable names against the prompt template referenced by the deployment.
     * <p>
     * Call this method before inference when template validation is required. It retrieves deployment metadata and, when present, the associated
     * prompt template. A deployment without an associated template expects no variables.
     *
     * @param parameters the deployment ID and project or space context
     * @param promptVariables the variables to send with the inference request, or {@code null} when none are supplied
     * @throws IllegalArgumentException if variable names are missing or unexpected
     * @throws UnsupportedOperationException if a custom deployment client does not support prompt-template retrieval
     */
    public void validatePromptVariables(FindByIdRequest parameters, Map<String, ?> promptVariables) {
        var deployment = findById(parameters);
        var promptId = ofNullable(deployment.entity()).map(DeploymentResource.DeploymentEntity::promptTemplate)
            .map(DeploymentResource.SimpleRel::id)
            .orElse(null);
        var expected = isNull(promptId) ? Set.<String>of() : client.promptVariableNames(parameters, promptId);
        var supplied = isNull(promptVariables) ? Set.<String>of() : promptVariables.keySet();
        if (!expected.equals(supplied)) {
            var missing = new LinkedHashSet<>(expected);
            missing.removeAll(supplied);
            var unexpected = new LinkedHashSet<>(supplied);
            unexpected.removeAll(expected);
            throw new IllegalArgumentException("Prompt variables do not match the deployment template. Missing %s. Unexpected %s."
                .formatted(missing, unexpected));
        }
    }

    @Override
    public TextGenerationResponse generate(TextGenerationRequest textGenerationRequest) {
        requireNonNull(textGenerationRequest, "textGenerationRequest cannot be null");

        // The input parameter can be null, if the prompt_template is used.

        var input = textGenerationRequest.input();
        var moderation = textGenerationRequest.moderation();
        var deploymentId = requireNonNull(textGenerationRequest.deploymentId(), "deploymentId must be provided");
        var parameters = requireNonNullElse(textGenerationRequest.parameters(), TextGenerationParameters.builder().build());

        logIgnoredParameters(parameters.modelId(), parameters.projectId(), parameters.spaceId());

        var textRequest =
            new TextRequest(null, null, null, input, parameters.toSanitized(), moderation);

        return client.generate(parameters.transactionId(), deploymentId, timeout, textRequest);
    }

    @Override
    public CompletableFuture<Void> generateStreaming(TextGenerationRequest textGenerationRequest, TextGenerationHandler handler) {
        requireNonNull(textGenerationRequest, "textGenerationRequest cannot be null");

        // The input parameter can be null, if the prompt_template is used.

        var input = textGenerationRequest.input();
        var deploymentId = requireNonNull(textGenerationRequest.deploymentId(), "deploymentId must be provided");
        var parameters = requireNonNullElse(textGenerationRequest.parameters(), TextGenerationParameters.builder().build());

        logIgnoredParameters(parameters.modelId(), parameters.projectId(), parameters.spaceId());

        var textGenRequest =
            new TextRequest(null, null, null, input, parameters.toSanitized(), textGenerationRequest.moderation());

        return client.generateStreaming(parameters.transactionId(), deploymentId, timeout, textGenRequest, handler);
    }

    /**
     * Sends a chat request to a deployment.
     *
     * @param chatRequest the {@link DeploymentChatRequest}
     * @return a {@link TextChatResponse} object containing the model's reply
     */
    @Override
    public TextChatResponse chat(DeploymentChatRequest chatRequest) {
        requireNonNull(chatRequest, "chatRequest cannot be null");

        var deploymentId = requireNonNull(chatRequest.deploymentId(), "deploymentId must be provided");
        var textChatRequest = buildTextChatRequest(chatRequest);
        var extractionTags = nonNull(chatRequest.thinking()) ? chatRequest.thinking().extractionTags() : null;
        var transactionId = nonNull(chatRequest.parameters()) && nonNull(chatRequest.parameters().transactionId())
            ? chatRequest.parameters().transactionId()
            : defaultParameters.transactionId();

        var chatResponse = client.chat(transactionId, deploymentId, timeout, textChatRequest);

        if (nonNull(messageInterceptor)) {
            var newChoices = messageInterceptor.intercept(new InterceptorContext<>(chatProvider, chatRequest, chatResponse));
            chatResponse = chatResponse.toBuilder()
                .choices(newChoices)
                .build();
        }

        if (nonNull(toolInterceptor)) {
            var newChoices = toolInterceptor.intercept(new InterceptorContext<>(chatProvider, chatRequest, chatResponse));
            chatResponse = chatResponse.toBuilder()
                .choices(newChoices)
                .build();
        }

        return ChatUtility.completeTextChatResponse(chatResponse, textChatRequest.toolChoiceOption(), extractionTags);
    }

    /**
     * Sends a streaming chat request.
     *
     * @param chatRequest the {@link DeploymentChatRequest}
     * @param onResponse a consumer that receives partial response tokens
     * @return a {@link CompletableFuture} that completes with the final {@link ChatResponse}
     */
    public CompletableFuture<ChatResponse> chatStreaming(DeploymentChatRequest chatRequest, Consumer<String> onResponse) {
        return chatStreaming(chatRequest, new ConsumerChatHandler(onResponse));
    }

    /**
     * Sends a streaming chat request, delivering response and reasoning tokens to separate consumers.
     *
     * @param chatRequest the {@link DeploymentChatRequest}
     * @param onResponse a consumer that receives partial response tokens
     * @param onThinking a consumer that receives partial reasoning tokens
     * @return a {@link CompletableFuture} that completes with the final {@link ChatResponse}
     */
    public CompletableFuture<ChatResponse> chatStreaming(DeploymentChatRequest chatRequest, Consumer<String> onResponse,
        Consumer<String> onThinking) {
        return chatStreaming(chatRequest, new ConsumerChatHandler(onResponse, onThinking));
    }

    /**
     * Sends a streaming chat request to a deployment.
     * <p>
     * Calling {@code cancel(...)} on the returned future stops the stream: the response body subscription is aborted and no further callback is
     * dispatched to the handler.
     *
     * @param chatRequest the {@link DeploymentChatRequest}
     * @param handler a {@link ChatHandler} implementation that receives partial responses, the complete response, and error notifications
     * @return a {@link CompletableFuture} that completes with the final {@link ChatResponse}
     */
    @Override
    public CompletableFuture<ChatResponse> chatStreaming(DeploymentChatRequest chatRequest, ChatHandler handler) {
        requireNonNull(chatRequest, "chatRequest cannot be null");
        requireNonNull(handler, "The chatHandler parameter can not be null");

        var deploymentId = requireNonNull(chatRequest.deploymentId(), "deploymentId must be provided");
        var textChatRequest = buildTextChatRequest(chatRequest);
        var extractionTags = nonNull(chatRequest.thinking()) ? chatRequest.thinking().extractionTags() : null;
        var transactionId = nonNull(chatRequest.parameters()) && nonNull(chatRequest.parameters().transactionId())
            ? chatRequest.parameters().transactionId()
            : defaultParameters.transactionId();
        var context = ChatClientContext.<DeploymentChatRequest>builder()
            .chatProvider(chatProvider)
            .chatRequest(chatRequest)
            .messageInterceptor(messageInterceptor)
            .partialResponseInterceptor(partialResponseInterceptor)
            .toolInterceptor(toolInterceptor)
            .extractionTags(extractionTags)
            .build();

        return client.chatStreaming(transactionId, deploymentId, textChatRequest, context, handler);
    }

    /**
     * Sends a chat request to a deployment using the provided message.
     *
     * @param deploymentId the unique identifier of the deployment
     * @param message Message to send.
     * @return a {@link TextChatResponse} object containing the model's reply
     */
    public TextChatResponse chat(String deploymentId, String message) {
        return chat(deploymentId, UserMessage.text(message));
    }

    /**
     * Sends a chat request to a deployment using the provided messages.
     *
     * @param deploymentId the unique identifier of the deployment
     * @param messages the list of chat messages representing the conversation history
     * @return a {@link TextChatResponse} object containing the model's reply
     */
    public TextChatResponse chat(String deploymentId, ChatMessage... messages) {
        return chat(deploymentId, Arrays.asList(messages));
    }

    /**
     * Sends a chat request to a deployment using the provided messages.
     *
     * @param deploymentId the unique identifier of the deployment
     * @param messages the list of chat messages representing the conversation history
     * @return a {@link TextChatResponse} object containing the model's reply
     */
    public TextChatResponse chat(String deploymentId, List<ChatMessage> messages) {
        return chat(deploymentId, messages, ChatParameters.builder().build());
    }

    /**
     * Sends a chat request to a deployment using the provided messages and tools.
     *
     * @param deploymentId the unique identifier of the deployment
     * @param messages the list of chat messages representing the conversation history
     * @param tools list of tools the model may call during generation
     * @return a {@link TextChatResponse} object containing the model's reply
     */
    public TextChatResponse chat(String deploymentId, List<ChatMessage> messages, Tool... tools) {
        return chat(deploymentId, messages, Arrays.asList(tools));
    }

    /**
     * Sends a chat request to a deployment using the provided messages and tools.
     *
     * @param deploymentId the unique identifier of the deployment
     * @param messages the list of chat messages representing the conversation history
     * @param tools list of tools the model may call during generation
     * @return a {@link TextChatResponse} object containing the model's reply
     */
    public TextChatResponse chat(String deploymentId, List<ChatMessage> messages, List<Tool> tools) {
        return chat(deploymentId, messages, null, tools);
    }

    /**
     * Sends a chat request to a deployment using the provided messages, and parameters.
     *
     * @param deploymentId the unique identifier of the deployment
     * @param messages the list of chat messages representing the conversation history
     * @param parameters parameters to customize the output generation
     * @return a {@link TextChatResponse} object containing the model's reply
     */
    public TextChatResponse chat(String deploymentId, List<ChatMessage> messages, ChatParameters parameters) {
        return chat(deploymentId, messages, parameters, null);
    }

    /**
     * Sends a chat request to a deployment using the provided messages, parameters and tools.
     *
     * @param deploymentId the unique identifier of the deployment
     * @param messages the list of chat messages representing the conversation history
     * @param parameters parameters to customize the output generation
     * @param tools list of tools the model may call during generation
     * @return a {@link TextChatResponse} object containing the model's reply
     */
    public TextChatResponse chat(String deploymentId, List<ChatMessage> messages, ChatParameters parameters, List<Tool> tools) {
        return chat(
            DeploymentChatRequest.builder()
                .deploymentId(deploymentId)
                .messages(messages)
                .parameters(parameters)
                .tools(tools)
                .build()
        );
    }

    /**
     * Sends a streaming chat request to a deployment using the provided message.
     *
     * @param deploymentId the unique identifier of the deployment
     * @param message Message to send.
     * @param handler a {@link ChatHandler} implementation
     * @return a {@link CompletableFuture} that completes with the final {@link ChatResponse}
     */
    public CompletableFuture<ChatResponse> chatStreaming(String deploymentId, String message, ChatHandler handler) {
        return chatStreaming(deploymentId, List.of(UserMessage.text(message)), handler);
    }

    /**
     * Sends a streaming chat request to a deployment using the provided messages.
     *
     * @param deploymentId the unique identifier of the deployment
     * @param messages the list of chat messages forming the prompt history
     * @param handler a {@link ChatHandler} implementation
     * @return a {@link CompletableFuture} that completes with the final {@link ChatResponse}
     */
    public CompletableFuture<ChatResponse> chatStreaming(String deploymentId, List<ChatMessage> messages, ChatHandler handler) {
        return chatStreaming(deploymentId, messages, (ChatParameters) null, handler);
    }

    /**
     * Sends a streaming chat request to a deployment using the provided messages and tools.
     *
     * @param deploymentId the unique identifier of the deployment
     * @param messages the list of chat messages forming the prompt history
     * @param tools the list of tools that the model may use
     * @param handler a {@link ChatHandler} implementation
     * @return a {@link CompletableFuture} that completes with the final {@link ChatResponse}
     */
    public CompletableFuture<ChatResponse> chatStreaming(String deploymentId, List<ChatMessage> messages, List<Tool> tools, ChatHandler handler) {
        return chatStreaming(deploymentId, messages, (ChatParameters) null, tools, handler);
    }

    /**
     * Sends a streaming chat request to a deployment using the provided messages and parameters.
     *
     * @param deploymentId the unique identifier of the deployment
     * @param messages the list of chat messages forming the prompt history
     * @param parameters additional optional parameters for the chat invocation
     * @param handler a {@link ChatHandler} implementation
     * @return a {@link CompletableFuture} that completes with the final {@link ChatResponse}
     */
    public CompletableFuture<ChatResponse> chatStreaming(String deploymentId, List<ChatMessage> messages, ChatParameters parameters,
        ChatHandler handler) {
        return chatStreaming(deploymentId, messages, parameters, (List<Tool>) null, handler);
    }

    /**
     * Sends a streaming chat request to a deployment using the provided message.
     *
     * @param deploymentId the unique identifier of the deployment
     * @param message the message to send
     * @param onResponse a consumer that receives partial response tokens
     * @return a {@link CompletableFuture} that completes with the final {@link ChatResponse}
     */
    public CompletableFuture<ChatResponse> chatStreaming(String deploymentId, String message, Consumer<String> onResponse) {
        return chatStreaming(deploymentId, List.of(UserMessage.text(message)), onResponse);
    }

    /**
     * Sends a streaming chat request to a deployment using the provided messages.
     *
     * @param deploymentId the unique identifier of the deployment
     * @param messages the list of chat messages forming the prompt history
     * @param onResponse a consumer that receives partial response tokens
     * @return a {@link CompletableFuture} that completes with the final {@link ChatResponse}
     */
    public CompletableFuture<ChatResponse> chatStreaming(String deploymentId, List<ChatMessage> messages, Consumer<String> onResponse) {
        return chatStreaming(deploymentId, messages, (ChatParameters) null, onResponse);
    }

    /**
     * Sends a streaming chat request to a deployment using the provided messages and tools.
     *
     * @param deploymentId the unique identifier of the deployment
     * @param messages the list of chat messages forming the prompt history
     * @param tools the list of tools that the model may use
     * @param handler a consumer that receives partial text responses
     * @return a {@link CompletableFuture} that completes with the final {@link ChatResponse}
     */
    public CompletableFuture<ChatResponse> chatStreaming(String deploymentId, List<ChatMessage> messages, List<Tool> tools,
        Consumer<String> handler) {
        return chatStreaming(deploymentId, messages, null, tools, handler);
    }

    /**
     * Sends a streaming chat request to a deployment using the provided messages and parameters.
     *
     * @param deploymentId the unique identifier of the deployment
     * @param messages the list of chat messages forming the prompt history
     * @param parameters additional optional parameters for the chat invocation
     * @param handler a consumer that receives partial text responses
     * @return a {@link CompletableFuture} that completes with the final {@link ChatResponse}
     */
    public CompletableFuture<ChatResponse> chatStreaming(String deploymentId, List<ChatMessage> messages, ChatParameters parameters,
        Consumer<String> handler) {
        return chatStreaming(deploymentId, messages, parameters, (List<Tool>) null, handler);
    }

    /**
     * Sends a streaming chat request to a deployment using the provided messages, parameters and tools.
     *
     * @param deploymentId the unique identifier of the deployment
     * @param messages the list of chat messages forming the prompt history
     * @param parameters additional optional parameters for the chat invocation
     * @param tools the list of tools that the model may use
     * @param handler a consumer that receives partial text responses
     * @return a {@link CompletableFuture} that completes with the final {@link ChatResponse}
     */
    public CompletableFuture<ChatResponse> chatStreaming(String deploymentId, List<ChatMessage> messages, ChatParameters parameters,
        List<Tool> tools, Consumer<String> handler) {
        return chatStreaming(deploymentId, messages, parameters, tools, new ConsumerChatHandler(handler));
    }

    /**
     * Sends a streaming chat request to a deployment using the provided message, delivering response and reasoning tokens to separate consumers.
     *
     * @param deploymentId the unique identifier of the deployment
     * @param message the message to send
     * @param onResponse a consumer that receives partial response tokens
     * @param onThinking a consumer that receives partial reasoning tokens
     * @return a {@link CompletableFuture} that completes with the final {@link ChatResponse}
     */
    public CompletableFuture<ChatResponse> chatStreaming(String deploymentId, String message, Consumer<String> onResponse,
        Consumer<String> onThinking) {
        return chatStreaming(deploymentId, List.of(UserMessage.text(message)), onResponse, onThinking);
    }

    /**
     * Sends a streaming chat request to a deployment using the provided messages, delivering response and reasoning tokens to separate consumers.
     *
     * @param deploymentId the unique identifier of the deployment
     * @param messages the list of chat messages forming the prompt history
     * @param onResponse a consumer that receives partial response tokens
     * @param onThinking a consumer that receives partial reasoning tokens
     * @return a {@link CompletableFuture} that completes with the final {@link ChatResponse}
     */
    public CompletableFuture<ChatResponse> chatStreaming(String deploymentId, List<ChatMessage> messages, Consumer<String> onResponse,
        Consumer<String> onThinking) {
        return chatStreaming(deploymentId, messages, (ChatParameters) null, (List<Tool>) null, new ConsumerChatHandler(onResponse, onThinking));
    }

    /**
     * Sends a streaming chat request to a deployment using the provided messages and parameters, delivering response and reasoning tokens to separate
     * consumers.
     *
     * @param deploymentId the unique identifier of the deployment
     * @param messages the list of chat messages forming the prompt history
     * @param parameters additional optional parameters for the chat invocation
     * @param onResponse a consumer that receives partial response tokens
     * @param onThinking a consumer that receives partial reasoning tokens
     * @return a {@link CompletableFuture} that completes with the final {@link ChatResponse}
     */
    public CompletableFuture<ChatResponse> chatStreaming(String deploymentId, List<ChatMessage> messages, ChatParameters parameters,
        Consumer<String> onResponse, Consumer<String> onThinking) {
        return chatStreaming(deploymentId, messages, parameters, (List<Tool>) null, onResponse, onThinking);
    }

    /**
     * Sends a streaming chat request to a deployment using the provided messages and tools, delivering response and reasoning tokens to separate
     * consumers.
     *
     * @param deploymentId the unique identifier of the deployment
     * @param messages the list of chat messages forming the prompt history
     * @param tools the list of tools that the model may use
     * @param onResponse a consumer that receives partial response tokens
     * @param onThinking a consumer that receives partial reasoning tokens
     * @return a {@link CompletableFuture} that completes with the final {@link ChatResponse}
     */
    public CompletableFuture<ChatResponse> chatStreaming(String deploymentId, List<ChatMessage> messages, List<Tool> tools,
        Consumer<String> onResponse, Consumer<String> onThinking) {
        return chatStreaming(deploymentId, messages, (ChatParameters) null, tools, onResponse, onThinking);
    }

    /**
     * Sends a streaming chat request to a deployment using the provided messages, parameters and tools, delivering response and reasoning tokens to
     * separate consumers.
     *
     * @param deploymentId the unique identifier of the deployment
     * @param messages the list of chat messages forming the prompt history
     * @param parameters additional optional parameters for the chat invocation
     * @param tools the list of tools that the model may use
     * @param onResponse a consumer that receives partial response tokens
     * @param onThinking a consumer that receives partial reasoning tokens
     * @return a {@link CompletableFuture} that completes with the final {@link ChatResponse}
     */
    public CompletableFuture<ChatResponse> chatStreaming(String deploymentId, List<ChatMessage> messages, ChatParameters parameters,
        List<Tool> tools, Consumer<String> onResponse, Consumer<String> onThinking) {
        return chatStreaming(deploymentId, messages, parameters, tools, new ConsumerChatHandler(onResponse, onThinking));
    }

    /**
     * Sends a streaming chat request to a deployment using the provided messages, parameters and tools.
     *
     * @param deploymentId the unique identifier of the deployment
     * @param messages the list of chat messages forming the prompt history
     * @param parameters additional optional parameters for the chat invocation
     * @param tools the list of tools that the model may use
     * @param handler a {@link ChatHandler} implementation
     * @return a {@link CompletableFuture} that completes with the final {@link ChatResponse}
     */
    public CompletableFuture<ChatResponse> chatStreaming(String deploymentId, List<ChatMessage> messages, ChatParameters parameters,
        List<Tool> tools, ChatHandler handler) {
        var chatRequest = DeploymentChatRequest.builder()
            .deploymentId(deploymentId)
            .messages(messages)
            .parameters(parameters)
            .tools(tools)
            .build();
        return chatStreaming(chatRequest, handler);
    }

    @Override
    public ForecastResponse forecast(TimeSeriesRequest timeSeriesRequest) {
        requireNonNull(timeSeriesRequest, "timeSeriesRequest cannot be null");

        var deploymentId = requireNonNull(timeSeriesRequest.deploymentId(), "deploymentId must be provided");
        var inputSchema = timeSeriesRequest.inputSchema();
        var data = timeSeriesRequest.data();
        var parameters = timeSeriesRequest.parameters();

        Parameters requestParameters = null;
        Map<String, List<Object>> futureData = null;
        String transactionId = null;

        if (nonNull(parameters)) {
            logIgnoredParameters(parameters.modelId(), parameters.projectId(), parameters.spaceId());
            requestParameters = parameters.toParameters();
            futureData = ofNullable(parameters.futureData()).map(p -> p.asMap()).orElse(null);
            transactionId = parameters.transactionId();
        }

        var forecastRequest = new ForecastRequest(null, null, null, data.asMap(), inputSchema, futureData, requestParameters);

        return client.forecast(transactionId, deploymentId, timeout, forecastRequest);
    }

    /**
     * Returns a new {@link Builder} instance.
     * <p>
     * <b>Example usage:</b>
     *
     * <pre>{@code
     * DeploymentService deploymentService = DeploymentService.builder()
     *     .baseUrl("https://...")  // or use CloudRegion
     *     .apiKey("my-api-key")    // creates an IBM Cloud Authenticator
     *     .build();
     * }</pre>
     *
     * @return {@link Builder} instance.
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Builds a {@link TextChatRequest} from the provided {@link DeploymentChatRequest}.
     *
     * @param chatRequest the {@link DeploymentChatRequest} object
     * @return a fully constructed {@link TextChatRequest} object
     */
    private TextChatRequest buildTextChatRequest(DeploymentChatRequest chatRequest) {
        var messages = chatRequest.messages();
        var tools = isNull(chatRequest.tools()) ? defaultTools : chatRequest.tools();
        tools = nonNull(tools) && !tools.isEmpty() ? tools : null;

        if (messages.stream().anyMatch(DeveloperMessage.class::isInstance))
            throw new IllegalArgumentException("Developer messages are supported only by the Model Gateway");

        if (messages.stream().anyMatch(ControlMessage.class::isInstance)
            && (isNull(chatRequest.thinking()) || isNull(chatRequest.thinking().extractionTags())))
            throw new IllegalArgumentException("Extraction tags are required when using control messages");

        var parameters = requireNonNullElse(chatRequest.parameters(), ChatParameters.builder().build());

        Boolean includeReasoning = null;
        String thinkingEffort = null;
        Map<String, Object> chatTemplateKwargs = null;
        if (nonNull(chatRequest.thinking())) {
            var thinking = chatRequest.thinking();
            includeReasoning = thinking.includeReasoning();
            thinkingEffort = nonNull(thinking.thinkingEffort()) ? thinking.thinkingEffort().getValue() : null;
            if (nonNull(thinking.enabled())) {
                chatTemplateKwargs = new LinkedHashMap<>();
                chatTemplateKwargs.put("thinking", thinking.enabled());
                chatTemplateKwargs.put("enable_thinking", thinking.enabled());
            }
        }

        logIgnoredParameters(parameters.modelId(), parameters.projectId(), parameters.spaceId());

        return TextChatRequest.builder()
            .messages(messages)
            .tools(tools)
            .toolChoiceOption(getOrDefault(parameters.toolChoiceOption(), defaultParameters.toolChoiceOption()))
            .toolChoice(getOrDefault(parameters.toolChoice(), defaultParameters.toolChoice()))
            .frequencyPenalty(getOrDefault(parameters.frequencyPenalty(), defaultParameters.frequencyPenalty()))
            .logitBias(getOrDefault(parameters.logitBias(), defaultParameters.logitBias()))
            .logprobs(getOrDefault(parameters.logprobs(), defaultParameters.logprobs()))
            .topLogprobs(getOrDefault(parameters.topLogprobs(), defaultParameters.topLogprobs()))
            .maxCompletionTokens(getOrDefault(parameters.maxCompletionTokens(), defaultParameters.maxCompletionTokens()))
            .n(getOrDefault(parameters.n(), defaultParameters.n()))
            .presencePenalty(getOrDefault(parameters.presencePenalty(), defaultParameters.presencePenalty()))
            .seed(getOrDefault(parameters.seed(), defaultParameters.seed()))
            .stop(getOrDefault(parameters.stop(), defaultParameters.stop()))
            .temperature(getOrDefault(parameters.temperature(), defaultParameters.temperature()))
            .topP(getOrDefault(parameters.topP(), defaultParameters.topP()))
            .responseFormat(getOrDefault(parameters.responseFormat(), defaultParameters.responseFormat()))
            .jsonSchema(getOrDefault(parameters.jsonSchema(), defaultParameters.jsonSchema()))
            .context(getOrDefault(parameters.context(), defaultParameters.context()))
            .timeLimit(getOrDefault(parameters.timeLimit(), defaultParameters.timeLimit()))
            .guidedChoice(getOrDefault(parameters.guidedChoice(), defaultParameters.guidedChoice()))
            .guidedRegex(getOrDefault(parameters.guidedRegex(), defaultParameters.guidedRegex()))
            .guidedGrammar(getOrDefault(parameters.guidedGrammar(), defaultParameters.guidedGrammar()))
            .includeReasoning(includeReasoning)
            .reasoningEffort(thinkingEffort)
            .chatTemplateKwargs(chatTemplateKwargs)
            .build();
    }

    /**
     * This method helps notify developers when they set parameters that are not applicable to deployments.
     *
     * @param modelId the model identifier, ignored in deployment context
     * @param projectId the project identifier, ignored in deployment context
     * @param spaceId the space identifier, ignored in deployment context
     */
    private void logIgnoredParameters(String modelId, String projectId, String spaceId) {
        if (nonNull(modelId))
            logger.info("The modelId parameter is ignored for the DeploymentService");

        if (nonNull(projectId))
            logger.info("The projectId parameter is ignored for the DeploymentService");

        if (nonNull(spaceId))
            logger.info("The spaceId parameter is ignored for the DeploymentService");
    }

    /**
     * Builder class for constructing {@link DeploymentService} instances with configurable parameters.
     */
    public final static class Builder extends WatsonxService.Builder<Builder> {
        private String platformUrl;
        private MessageInterceptor<DeploymentChatRequest> messageInterceptor;
        private PartialResponseInterceptor<DeploymentChatRequest> partialResponseInterceptor;
        private ToolInterceptor<DeploymentChatRequest> toolInterceptor;
        private ChatParameters defaultParameters;
        private List<Tool> defaultTools;

        private Builder() {}

        /**
         * Sets the platform API base URL for prompt-template validation when it differs from the deployment endpoint.
         *
         * @param platformUrl the platform API URL without an API path
         * @return this builder
         */
        public Builder platformUrl(String platformUrl) {
            this.platformUrl = requireNonNull(platformUrl, "platformUrl cannot be null");
            return this;
        }

        /**
         * Sets the default {@link ChatParameters} that will be applied to all chat requests when no specific parameters are provided.
         * <p>
         * These default values serve as fallbacks for any parameter not explicitly set. When parameters are provided in the chat method call, they
         * will take precedence over these default parameters.
         *
         * @param parameters the default chat parameters to use
         */
        public Builder parameters(ChatParameters parameters) {
            this.defaultParameters = parameters;
            return this;
        }

        /**
         * Registers a {@link MessageInterceptor} used to modify or sanitize the assistant's textual content before it is returned to the caller.
         * <p>
         * The interceptor is invoked once per assistant message with the complete content, both on non-streaming responses and on the aggregated
         * message of a streaming session.
         * <p>
         * <b>Example:</b>
         *
         * <pre>{@code
         * DeploymentService.builder().messageInterceptor((ctx, content) -> content.replace("error", "issue"));
         * }</pre>
         *
         * @param messageInterceptor the interceptor to apply
         */
        public Builder messageInterceptor(MessageInterceptor<DeploymentChatRequest> messageInterceptor) {
            this.messageInterceptor = messageInterceptor;
            return this;
        }

        /**
         * Registers a {@link PartialResponseInterceptor} used to modify each partial response before it is delivered to
         * {@link ChatHandler#onPartialResponse}.
         * <p>
         * This interceptor has no effect on non-streaming requests and does not alter the {@link ChatResponse} delivered to
         * {@link ChatHandler#onCompleteResponse}.
         * <p>
         * <b>Example:</b>
         *
         * <pre>{@code
         * DeploymentService.builder().partialResponseInterceptor((ctx, partialResponse) -> partialResponse.toUpperCase());
         * }</pre>
         *
         * @param partialResponseInterceptor the interceptor to apply
         */
        public Builder partialResponseInterceptor(PartialResponseInterceptor<DeploymentChatRequest> partialResponseInterceptor) {
            this.partialResponseInterceptor = partialResponseInterceptor;
            return this;
        }

        /**
         * Registers a {@link ToolInterceptor} to modify or normalize function call arguments before tool execution.
         * <p>
         * This interceptor is applied to every function call appearing in the assistant message. It is invoked both for standard responses and for
         * aggregated tool-call data in streaming mode.
         * <p>
         * <b>Example:</b>
         *
         * <pre>{@code
         * ChatService.builder()
         *     .toolInterceptor((request, fc) -> {
         *         var args = fc.arguments();
         *         return (nonNull(args) && args.startsWith("\""))
         *             ? fc.withArguments(Json.fromJson(args, String.class))
         *             : fc;
         *     });
         * }</pre>
         *
         * @param toolInterceptor the interceptor to apply
         */
        public Builder toolInterceptor(ToolInterceptor<DeploymentChatRequest> toolInterceptor) {
            this.toolInterceptor = toolInterceptor;
            return this;
        }

        /**
         * Sets the default tools that will be available to the model during chat interactions.
         *
         * @param executableTools list of {@link ExecutableTool} objects to set as defaults
         */
        public Builder tools(ExecutableTool... executableTools) {
            return tools(Arrays.stream(executableTools).map(ExecutableTool::schema).toList());
        }

        /**
         * Sets the default tools that will be available to the model during chat interactions.
         * <p>
         * These tools will be used in all chat requests unless explicitly overridden by passing tools directly to the chat methods. If tools are
         * provided in the chat method call, they will take precedence over these default tools.
         *
         * @param tools list of {@link Tool} objects to set as defaults
         */
        public Builder tools(Tool... tools) {
            return tools(Arrays.asList(tools));
        }

        /**
         * Sets the default tools that will be available to the model during chat interactions.
         * <p>
         * These tools will be used in all chat requests unless explicitly overridden by passing tools directly to the chat methods. If tools are
         * provided in the chat method call, they will take precedence over these default tools.
         *
         * @param tools list of {@link Tool} objects to set as defaults
         */
        public Builder tools(List<Tool> tools) {
            this.defaultTools = tools;
            return this;
        }

        /**
         * Returns a copy of this builder without the registered interceptors.
         * <p>
         * The service built from it backs the {@link ChatProvider} handed to the interceptors, so that a request re-issued from within an interceptor
         * reaches the deployment without triggering the interceptors again.
         */
        private Builder copyWithoutInterceptors() {
            var copy = new Builder().copyFrom(this).tools(defaultTools);
            copy.platformUrl = platformUrl;
            return copy;
        }

        /**
         * Builds a {@link DeploymentService} instance using the configured parameters.
         *
         * @return a new instance of {@link DeploymentService}
         */
        public DeploymentService build() {
            return new DeploymentService(this);
        }
    }
}
