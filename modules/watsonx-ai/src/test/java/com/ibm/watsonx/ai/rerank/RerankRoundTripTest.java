/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.rerank;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import com.ibm.watsonx.ai.core.Json;
import com.ibm.watsonx.ai.rerank.RerankPayload.Parameters;
import com.ibm.watsonx.ai.rerank.RerankPayload.RerankInput;
import com.ibm.watsonx.ai.rerank.RerankPayload.ReturnOptions;
import com.ibm.watsonx.ai.rerank.RerankResponse.RerankInputResult;
import com.ibm.watsonx.ai.rerank.RerankResponse.RerankResult;

public class RerankRoundTripTest {

    @Test
    void should_round_trip_the_rerank_payload() {
        var request = new RerankPayload("rerank-model", List.of(new RerankInput("Example text")), "Example query", null, "project-id",
            new Parameters(50, new ReturnOptions(1, true, true)), null);
        var json = Json.toJson(request);

        JSONAssert.assertEquals("""
            {
                "model_id": "rerank-model",
                "inputs": [{"text": "Example text"}],
                "query": "Example query",
                "project_id": "project-id",
                "parameters": {"truncate_input_tokens": 50, "return_options": {"top_n": 1, "inputs": true, "query": true}}
            }
            """, json, true);
        assertEquals(request, Json.fromJson(json, RerankPayload.class));
    }

    @Test
    void should_round_trip_the_rerank_response() {
        var response = new RerankResponse("rerank-model", List.of(new RerankResult(1, 0.875, new RerankInputResult("Example text"))),
            "2026-12-01T12:00:00Z", 4, "1.0.0", "Example query");
        var json = Json.toJson(response);

        JSONAssert.assertEquals("""
            {
                "model_id": "rerank-model",
                "results": [{"index": 1, "score": 0.875, "input": {"text": "Example text"}}],
                "created_at": "2026-12-01T12:00:00Z",
                "input_token_count": 4,
                "model_version": "1.0.0",
                "query": "Example query"
            }
            """, json, true);
        assertEquals(response, Json.fromJson(json, RerankResponse.class));
    }
}
