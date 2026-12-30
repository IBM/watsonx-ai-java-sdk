/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.embedding;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import com.ibm.watsonx.ai.core.Json;

public class EmbeddingRoundTripTest {

    @Test
    void should_round_trip_the_embedding_payload() {
        var request = new EmbeddingPayload("embedding-model", null, "project-id", List.of("Example text"),
            new EmbeddingRequestParameters(50, new EmbeddingRequestParameters.ReturnOptions(true)), null);
        var json = Json.toJson(request);

        JSONAssert.assertEquals("""
            {
                "model_id": "embedding-model",
                "project_id": "project-id",
                "inputs": ["Example text"],
                "parameters": {"truncate_input_tokens": 50, "return_options": {"input_text": true}}
            }
            """, json, true);
        assertEquals(request, Json.fromJson(json, EmbeddingPayload.class));
    }

    @Test
    void should_round_trip_the_embedding_response() {
        var response = new EmbeddingResponse("embedding-model", "2026-12-01T12:00:00Z",
            List.of(new EmbeddingResponse.Result(List.of(1.25f, -0.5f), "Example text")), 4);
        var json = Json.toJson(response);

        JSONAssert.assertEquals("""
            {
                "model_id": "embedding-model",
                "created_at": "2026-12-01T12:00:00Z",
                "results": [{"embedding": [1.25, -0.5], "input": "Example text"}],
                "input_token_count": 4
            }
            """, json, true);
        assertEquals(response, Json.fromJson(json, EmbeddingResponse.class));
    }
}
