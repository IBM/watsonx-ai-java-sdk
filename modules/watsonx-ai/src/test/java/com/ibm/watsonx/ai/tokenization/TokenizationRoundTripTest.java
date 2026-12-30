/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.tokenization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import com.ibm.watsonx.ai.core.Json;

public class TokenizationRoundTripTest {

    @Test
    void should_round_trip_the_tokenization_request() {
        var request = new TokenizationRequest("tokenizer-model", "hello world", "project-id", null,
            new TokenizationRequest.Parameters(true), null);
        var json = Json.toJson(request);

        JSONAssert.assertEquals("""
            {"model_id": "tokenizer-model", "input": "hello world", "project_id": "project-id", "parameters": {"return_tokens": true}}
            """, json, true);
        assertEquals(request, Json.fromJson(json, TokenizationRequest.class));
    }

    @Test
    void should_round_trip_the_tokenization_response() {
        var response = new TokenizationResponse("tokenizer-model", new TokenizationResponse.Result(2, List.of("hello", " world")));
        var json = Json.toJson(response);

        JSONAssert.assertEquals("""
            {"model_id": "tokenizer-model", "result": {"token_count": 2, "tokens": ["hello", " world"]}}
            """, json, true);
        assertEquals(response, Json.fromJson(json, TokenizationResponse.class));
    }
}
