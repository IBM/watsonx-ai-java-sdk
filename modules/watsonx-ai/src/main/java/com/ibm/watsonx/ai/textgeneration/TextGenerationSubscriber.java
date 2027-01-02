/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.textgeneration;

import static java.util.Objects.isNull;
import static java.util.Objects.nonNull;
import static java.util.Optional.ofNullable;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import com.ibm.watsonx.ai.core.Json;
import com.ibm.watsonx.ai.textgeneration.TextGenerationResponse.ModerationResult;
import com.ibm.watsonx.ai.textgeneration.TextGenerationResponse.ModerationResults;
import com.ibm.watsonx.ai.textgeneration.TextGenerationResponse.Result;
import com.ibm.watsonx.ai.textgeneration.TextGenerationResponse.SystemDetails;
import com.ibm.watsonx.ai.textgeneration.TextGenerationResponse.SystemWarning;
import com.ibm.watsonx.ai.textgeneration.TextGenerationResponse.TokenInfo;

/**
 * Subscriber abstraction for consuming raw SSE messages from the watsonx.ai Text Generation Streaming API.
 */
public interface TextGenerationSubscriber {

    /**
     * Called when a new message chunk is received from the server.
     *
     * @param partialMessage the raw SSE event payload
     */
    void onNext(String partialMessage);

    /**
     * Called if an error occurs during streaming.
     *
     * @param throwable the error that occurred
     */
    void onError(Throwable throwable);

    /**
     * Called once the streaming session has completed successfully.
     */
    void onComplete();

    /**
     * Handles an error by invoking the {@link TextGenerationHandler}'s {@code onError} callback if the given throwable is non-null.
     *
     * @param t the {@link Throwable} to handle
     * @param handler the {@link TextGenerationHandler} that should be notified of the error
     * @return always {@code null}, enabling direct use in async exception handlers
     */
    static Void handleError(Throwable t, TextGenerationHandler handler) {
        ofNullable(t).ifPresent(handler::onError);
        return null;
    }

    /**
     * Creates a {@link TextGenerationSubscriber} that processes streamed text generation responses and accumulates text and associated metadata.
     * <p>
     * Callback failures propagate to the caller, which is responsible for reporting the error and completing the streaming operation.
     *
     * @param handler the {@link TextGenerationHandler} that will receive callbacks during streaming
     * @return a new {@link TextGenerationSubscriber} instance for processing SSE events
     */
    static TextGenerationSubscriber createSubscriber(TextGenerationHandler handler) {
        return new TextGenerationSubscriber() {
            private volatile String modelId;
            private volatile String createdAt;
            private volatile String modelVersion;
            private volatile int inputTokenCount;
            private volatile int generatedTokenCount;
            private volatile String stopReason;
            private volatile Integer seed;
            private volatile boolean pendingSSEError = false;
            private final StringBuffer buffer = new StringBuffer();
            private List<TokenInfo> generatedTokens;
            private List<TokenInfo> inputTokens;
            private boolean moderationReceived;
            private List<ModerationResult> hapMatches;
            private List<ModerationResult> piiMatches;
            private List<ModerationResult> graniteGuardianMatches;
            private boolean systemReceived;
            private Set<SystemWarning> warnings;

            @Override
            public void onNext(String partialMessage) {


                if (isNull(partialMessage) || partialMessage.isBlank())
                    return;

                if (partialMessage.startsWith("event: error")) {
                    pendingSSEError = true;
                    return;
                }

                if (!partialMessage.startsWith("data:"))
                    return;

                var messageData = partialMessage.substring("data:".length());
                if (messageData.startsWith(" "))
                    messageData = messageData.substring(1);

                if (pendingSSEError) {
                    pendingSSEError = false;
                    throw new RuntimeException(messageData);
                }

                if (messageData.isBlank())
                    return;

                var chunk = Json.fromJson(messageData, TextGenerationResponse.class);

                if (isNull(modelId))
                    modelId = chunk.modelId();
                if (isNull(createdAt))
                    createdAt = chunk.createdAt();
                if (isNull(modelVersion))
                    modelVersion = chunk.modelVersion();

                if (nonNull(chunk.system())) {
                    systemReceived = true;
                    if (nonNull(chunk.system().warnings())) {
                        if (isNull(warnings))
                            warnings = new LinkedHashSet<>();
                        warnings.addAll(chunk.system().warnings());
                    }
                }

                if (isNull(chunk.results()) || chunk.results().isEmpty())
                    return;

                var result = chunk.results().get(0);

                // Some chunks report zero after the initial prompt token count.
                if (nonNull(result.inputTokenCount()))
                    inputTokenCount = Math.max(inputTokenCount, result.inputTokenCount());

                // The generated token count already includes previous chunks.
                if (nonNull(result.generatedTokenCount()))
                    generatedTokenCount = result.generatedTokenCount();

                if (nonNull(result.stopReason()))
                    stopReason = result.stopReason();

                if (isNull(seed))
                    seed = result.seed();

                var chunkTokens = result.generatedTokens();
                if (nonNull(chunkTokens) && nonNull(result.generatedTokenCount()) && chunkTokens.size() == result.generatedTokenCount())
                    generatedTokens = new ArrayList<>(chunkTokens);
                else
                    generatedTokens = append(generatedTokens, chunkTokens);

                if (isNull(inputTokens) || inputTokens.isEmpty())
                    inputTokens = result.inputTokens();

                if (nonNull(result.moderations())) {
                    var moderations = result.moderations();
                    moderationReceived = true;
                    hapMatches = append(hapMatches, moderations.hapMatches());
                    piiMatches = append(piiMatches, moderations.piiMatches());
                    graniteGuardianMatches = append(graniteGuardianMatches, moderations.graniteGuardianMatches());
                }

                if (nonNull(result.generatedText()) && !result.generatedText().isEmpty()) {
                    buffer.append(result.generatedText());

                    handler.onPartialResponse(result.generatedText());
                }
            }

            @Override
            public void onError(Throwable throwable) {
                handler.onError(throwable);
            }

            @Override
            public void onComplete() {
                var moderations = moderationReceived ? ModerationResults.ofMatches(hapMatches, piiMatches, graniteGuardianMatches) : null;
                var result = List.of(new Result(buffer.toString(), stopReason, generatedTokenCount,
                    inputTokenCount, seed, generatedTokens, inputTokens, moderations));
                var system = systemReceived ? new SystemDetails(isNull(warnings) ? null : List.copyOf(warnings)) : null;

                handler.onCompleteResponse(new TextGenerationResponse(modelId, createdAt, modelVersion, result, system));
            }
        };
    }

    private static <T> List<T> append(List<T> accumulated, List<T> values) {
        if (isNull(values))
            return accumulated;
        if (isNull(accumulated))
            return new ArrayList<>(values);
        accumulated.addAll(values);
        return accumulated;
    }
}
