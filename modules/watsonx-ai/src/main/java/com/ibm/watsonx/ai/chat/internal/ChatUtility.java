/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.chat.internal;

import static com.ibm.watsonx.ai.core.internal.Utils.getOrDefault;
import static java.util.Objects.isNull;
import static java.util.Objects.nonNull;
import static java.util.Objects.requireNonNullElse;
import java.util.LinkedHashMap;
import java.util.Map;
import com.ibm.watsonx.ai.chat.ChatRequest;
import com.ibm.watsonx.ai.chat.TextChatResponse;
import com.ibm.watsonx.ai.chat.model.BaseChatParameters.ToolChoiceOption;
import com.ibm.watsonx.ai.chat.model.ChatParameters;
import com.ibm.watsonx.ai.chat.model.ControlMessage;
import com.ibm.watsonx.ai.chat.model.DeveloperMessage;
import com.ibm.watsonx.ai.chat.model.ExtractionTags;
import com.ibm.watsonx.ai.chat.model.FinishReason;
import com.ibm.watsonx.ai.chat.model.TextChatRequest;

public class ChatUtility {

    /**
     * Builds a {@link TextChatRequest} from the provided {@link ChatRequest}.
     *
     * @param chatRequest the {@link ChatRequest} object
     * @return a fully constructed {@link TextChatRequest} object
     */
    public static TextChatRequest buildTextChatRequest(ChatRequest chatRequest, ChatParameters defaultParameters) {

        var messages = chatRequest.messages();
        var tools = nonNull(chatRequest.tools()) && !chatRequest.tools().isEmpty() ? chatRequest.tools() : null;

        var parameters = requireNonNullElse(chatRequest.parameters(), ChatParameters.builder().build());
        defaultParameters = requireNonNullElse(defaultParameters, ChatParameters.builder().build());

        if (messages.stream().anyMatch(DeveloperMessage.class::isInstance))
            throw new IllegalArgumentException("Developer messages are supported only by the Model Gateway");

        if (messages.stream().anyMatch(ControlMessage.class::isInstance)
            && (isNull(chatRequest.thinking()) || isNull(chatRequest.thinking().extractionTags())))
            throw new IllegalArgumentException("Extraction tags are required when using control messages");

        boolean hasRequestScope = nonNull(parameters.projectId()) || nonNull(parameters.spaceId());
        var projectId = hasRequestScope ? parameters.projectId() : defaultParameters.projectId();
        var spaceId = hasRequestScope ? parameters.spaceId() : defaultParameters.spaceId();

        var modelId = nonNull(parameters.modelId())
            ? parameters.modelId()
            : defaultParameters.modelId();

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

        return TextChatRequest.builder()
            .modelId(modelId)
            .projectId(projectId)
            .spaceId(spaceId)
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
            .moderations(chatRequest.moderations())
            .crypto(getOrDefault(parameters.crypto(), defaultParameters.crypto()))
            .build();
    }

    /**
     * Applies extraction tags and infers a missing finish reason for choices that contain required tool calls.
     */
    public static TextChatResponse completeTextChatResponse(TextChatResponse response, String toolChoiceOption, ExtractionTags extractionTags) {
        var builder = response.toBuilder().extractionTags(extractionTags);
        if (ToolChoiceOption.REQUIRED.value().equals(toolChoiceOption) && nonNull(response.choices())) {
            builder.choices(response.choices().stream()
                .map(choice -> {
                    var reason = choice.finishReason();
                    var message = choice.message();
                    if ((isNull(reason) || reason.isBlank()) && nonNull(message) && nonNull(message.toolCalls()) && !message.toolCalls().isEmpty())
                        return choice.withFinishReason(FinishReason.TOOL_CALLS);
                    return choice;
                }).toList());
        }
        return builder.build();
    }
}
