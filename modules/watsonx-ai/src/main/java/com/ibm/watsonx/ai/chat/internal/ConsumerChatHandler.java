/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.chat.internal;

import static java.util.Objects.requireNonNull;
import java.util.function.Consumer;
import com.ibm.watsonx.ai.chat.ChatHandler;
import com.ibm.watsonx.ai.chat.model.PartialChatResponse;

/**
 * Adapts stream consumers that receive errors through the returned future.
 */
public final class ConsumerChatHandler implements ChatHandler {
    private final Consumer<String> onResponse;
    private final Consumer<String> onThinking;

    public ConsumerChatHandler(Consumer<String> onResponse) {
        this(onResponse, ignored -> {});
    }

    public ConsumerChatHandler(Consumer<String> onResponse, Consumer<String> onThinking) {
        this.onResponse = requireNonNull(onResponse, "onResponse cannot be null");
        this.onThinking = requireNonNull(onThinking, "onThinking cannot be null");
    }

    @Override
    public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {
        onResponse.accept(partialResponse);
    }

    @Override
    public void onPartialThinking(String partialThinking, PartialChatResponse partialChatResponse) {
        onThinking.accept(partialThinking);
    }

    @Override
    public boolean failOnFirstError() {
        return true;
    }
}
