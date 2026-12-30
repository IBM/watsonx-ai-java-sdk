/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import com.ibm.watsonx.ai.core.Json;
import com.ibm.watsonx.ai.tool.ToolRequest.StructuredInput;
import com.ibm.watsonx.ai.tool.ToolRequest.UnstructuredInput;

public class ToolRequestRoundTripTest {

    @Test
    void should_round_trip_a_structured_input_tool_request() {
        var request = ToolRequest.structuredInput("Example", Map.of("query", "Rome"), Map.of("limit", 5));

        var json = Json.toJson(request);

        JSONAssert.assertEquals("""
            {"tool_name": "Example", "input": {"query": "Rome"}, "config": {"limit": 5}}
            """, json, true);
        assertEquals(request, Json.fromJson(json, StructuredInput.class));
    }

    @Test
    void should_round_trip_an_unstructured_input_tool_request() {
        var request = ToolRequest.unstructuredInput("Example", "Rome");

        var json = Json.toJson(request);

        JSONAssert.assertEquals("""
            {"tool_name": "Example", "input": "Rome"}
            """, json, true);
        assertEquals(request, Json.fromJson(json, UnstructuredInput.class));
    }
}
