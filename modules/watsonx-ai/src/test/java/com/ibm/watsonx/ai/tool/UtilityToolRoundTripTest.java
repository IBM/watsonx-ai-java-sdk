/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import com.ibm.watsonx.ai.core.Json;
import com.ibm.watsonx.ai.core.spi.json.TypeToken;
import com.ibm.watsonx.ai.tool.ToolService.Resources;
import com.ibm.watsonx.ai.tool.builtin.GoogleSearchTool.GoogleSearchResult;
import com.ibm.watsonx.ai.tool.builtin.TavilySearchTool.TavilySearchResult;

public class UtilityToolRoundTripTest {

    static final String TOOL_JSON = """
        {
          "name": "GoogleSearch",
          "description": "Search for online trends, news, current events, real-time information, or research topics.",
          "agent_description": "Search for online trends, news, current events, real-time information, or research topics.",
          "input_schema": {
            "type": "object",
            "properties": {
              "q": {
                "type": "string"
              }
            },
            "required": ["q"]
          },
          "config_schema": {
            "title": "config schema for GoogleSearch tool",
            "type": "object",
            "properties": {
              "maxResults": {
                "title": "Max number of results to return",
                "type": "integer",
                "minimum": 1,
                "maximum": 20,
                "wx_ui_name": "Max results",
                "wx_ui_field_type": "numberInput",
                "wx_ui_default": 10
              }
            }
          }
        }""";

    @Test
    @SuppressWarnings("unchecked")
    void should_round_trip_utility_tool_with_input_and_config_schema() throws Exception {

        var tool = Json.fromJson(TOOL_JSON, UtilityTool.class);

        assertEquals("GoogleSearch", tool.name());
        assertEquals(List.of("q"), tool.inputSchema().get("required"));
        assertThrows(UnsupportedOperationException.class, () -> tool.configSchema().put("changed", "changed"));
        assertThrows(UnsupportedOperationException.class, () -> ((List<String>) tool.inputSchema().get("required")).add("changed"));

        var json = Json.toJson(tool);
        JSONAssert.assertEquals(TOOL_JSON, json, true);
        assertEquals(tool, Json.fromJson(json, UtilityTool.class));
    }

    @Test
    void should_round_trip_the_utility_tool_list_response() throws Exception {

        var response = "{\"resources\":[" + TOOL_JSON + "]}";
        var resources = Json.fromJson(response, Resources.class);

        assertEquals(1, resources.resources().size());
        var json = Json.toJson(resources);
        JSONAssert.assertEquals(response, json, true);
        assertEquals(resources, Json.fromJson(json, Resources.class));
    }

    @Test
    void should_round_trip_google_search_results() {
        var results = List.of(new GoogleSearchResult("Example", "Search result", "https://example.com"));
        var json = Json.toJson(results);

        JSONAssert.assertEquals("""
            [{"title": "Example", "description": "Search result", "url": "https://example.com"}]
            """, json, true);
        assertEquals(results, Json.fromJson(json, TypeToken.listOf(GoogleSearchResult.class)));
    }

    @Test
    void should_round_trip_tavily_search_results() {
        var results = List.of(new TavilySearchResult("Example", "https://example.com", "Search result", 0.75));
        var json = Json.toJson(results);

        JSONAssert.assertEquals("""
            [{"title": "Example", "url": "https://example.com", "content": "Search result", "score": 0.75}]
            """, json, true);
        assertEquals(results, Json.fromJson(json, TypeToken.listOf(TavilySearchResult.class)));
    }
}
