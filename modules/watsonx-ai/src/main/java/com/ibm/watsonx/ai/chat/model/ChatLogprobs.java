/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.chat.model;

import static java.util.Objects.isNull;
import java.util.List;

/**
 * Token log probabilities returned for a chat choice.
 *
 * @param content log probabilities for tokens in the generated content
 * @param refusal log probabilities for tokens in the refusal message
 */
public record ChatLogprobs(List<Token> content, List<Token> refusal) {

    public ChatLogprobs {
        content = isNull(content) ? null : List.copyOf(content);
        refusal = isNull(refusal) ? null : List.copyOf(refusal);
    }

    /**
     * A generated token and its alternatives.
     *
     * @param token the token text
     * @param logprob the token log probability
     * @param bytes the UTF-8 bytes of the token, if provided
     * @param topLogprobs alternative tokens and their log probabilities, if requested
     */
    public record Token(String token, Double logprob, List<Integer> bytes, List<Alternative> topLogprobs) {
        public Token {
            bytes = isNull(bytes) ? null : List.copyOf(bytes);
            topLogprobs = isNull(topLogprobs) ? null : List.copyOf(topLogprobs);
        }
    }

    /**
     * An alternative token at a generation position.
     *
     * @param token the token text
     * @param logprob the token log probability
     * @param bytes the UTF-8 bytes of the token, if provided
     */
    public record Alternative(String token, Double logprob, List<Integer> bytes) {
        public Alternative {
            bytes = isNull(bytes) ? null : List.copyOf(bytes);
        }
    }
}
