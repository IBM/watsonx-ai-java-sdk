/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.textgeneration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import com.ibm.watsonx.ai.core.Json;
import com.ibm.watsonx.ai.textgeneration.Moderation.InputRanges;
import com.ibm.watsonx.ai.textgeneration.Moderation.TextModeration;
import com.ibm.watsonx.ai.textgeneration.TextGenerationParameters.ReturnOptions;
import com.ibm.watsonx.ai.textgeneration.TextGenerationResponse.ModerationResult;
import com.ibm.watsonx.ai.textgeneration.TextGenerationResponse.ModerationResults;

public class TextGenerationRoundTripTest {

    @Test
    void should_round_trip_the_text_generation_payload() {
        var request = new TextRequest("generation-model", null, "project-id", "Example prompt",
            TextGenerationParameters.builder().maxNewTokens(12).build(), null);
        var json = Json.toJson(request);

        JSONAssert.assertEquals("""
            {
                "model_id": "generation-model",
                "project_id": "project-id",
                "input": "Example prompt",
                "parameters": {"max_new_tokens": 12}
            }
            """, json, true);
        assertEquals(request, Json.fromJson(json, TextRequest.class));
    }

    @Test
    void should_round_trip_text_generation_results_with_tokens_and_moderation() {
        var expected = """
            {
                "model_id": "generation-model",
                "created_at": "2026-12-01T12:00:00Z",
                "model_version": "1.0.0",
                "results": [{
                    "generated_text": "Hello",
                    "stop_reason": "eos_token",
                    "generated_token_count": 1,
                    "input_token_count": 1,
                    "seed": 42,
                    "generated_tokens": [{"text": "Hello", "logprob": -0.25, "rank": 1,
                        "top_tokens": [{"text": "Hello", "logprob": -0.25}]}],
                    "input_tokens": [{"text": "Greet", "logprob": -0.5, "rank": 1}],
                    "moderations": {
                        "hap": {"score": 0.125, "input": false, "position": {"start": 0, "end": 5}, "entity": "example", "word": "Hello"}
                    }
                }],
                "system": {"warnings": [{
                    "id": "limit_changed",
                    "message": "The token limit was adjusted.",
                    "more_info": "https://example.com/limits",
                    "additional_properties": {"new_value": 64}
                }]}
            }
            """;
        var response = Json.fromJson(expected, TextGenerationResponse.class);
        assertEquals("Hello", response.toText());
        assertEquals("Hello", response.results().get(0).generatedTokens().get(0).topTokens().get(0).text());
        var moderations = response.results().get(0).moderations();
        assertEquals(5, moderations.hap().position().end());
        assertEquals(List.of(moderations.hap()), moderations.hapMatches());
        assertNull(moderations.piiMatches());
        assertNull(moderations.graniteGuardianMatches());
        assertEquals("limit_changed", response.system().warnings().get(0).id());

        var json = Json.toJson(response);
        JSONAssert.assertEquals(expected, json, true);
        assertEquals(response, Json.fromJson(json, TextGenerationResponse.class));
    }

    @Test
    void should_round_trip_lists_of_moderation_matches() {
        var expected = """
            {
                "model_id": "generation-model",
                "results": [{
                    "generated_text": "",
                    "moderations": {
                        "hap": [],
                        "pii": [
                            {"score": 0.75, "input": true, "entity": "EmailAddress", "position": {"start": 0, "end": 16}},
                            {"score": 0.875, "input": true, "entity": "PhoneNumber", "position": {"start": 17, "end": 29}}
                        ],
                        "granite_guardian": [
                            {"score": 0.5, "input": true, "entity": "RiskA"},
                            {"score": 0.25, "input": false, "entity": "RiskB"}
                        ]
                    }
                }]
            }
            """;

        var response = Json.fromJson(expected, TextGenerationResponse.class);
        var moderations = response.results().get(0).moderations();
        assertEquals(List.of(), moderations.hapMatches());
        assertNull(moderations.hap());
        assertEquals(List.of("EmailAddress", "PhoneNumber"), moderations.piiMatches().stream().map(ModerationResult::entity).toList());
        assertEquals("EmailAddress", moderations.pii().entity());
        assertEquals(List.of("RiskA", "RiskB"), moderations.graniteGuardianMatches().stream().map(ModerationResult::entity).toList());
        assertEquals("RiskA", moderations.graniteGuardian().entity());

        var json = Json.toJson(response);
        JSONAssert.assertEquals(expected, json, true);
        assertEquals(response, Json.fromJson(json, TextGenerationResponse.class));
    }

    @Test
    void should_write_a_single_moderation_match_as_an_object() {
        var input = """
            {
                "model_id": "generation-model",
                "results": [{
                    "generated_text": "",
                    "moderations": {
                        "pii": [{"score": 0.75, "input": true, "entity": "EmailAddress", "position": {"start": 0, "end": 16}}]
                    }
                }]
            }
            """;
        var expected = """
            {
                "model_id": "generation-model",
                "results": [{
                    "generated_text": "",
                    "moderations": {
                        "pii": {"score": 0.75, "input": true, "entity": "EmailAddress", "position": {"start": 0, "end": 16}}
                    }
                }]
            }
            """;

        var response = Json.fromJson(input, TextGenerationResponse.class);
        assertEquals(1, response.results().get(0).moderations().piiMatches().size());

        var json = Json.toJson(response);
        JSONAssert.assertEquals(expected, json, true);
        assertEquals(response, Json.fromJson(json, TextGenerationResponse.class));
    }

    @Test
    void should_copy_and_expose_immutable_moderation_matches() {
        var match = new ModerationResult(0.75f, true, null, "EmailAddress", null);
        var matches = new ArrayList<>(List.of(match));
        var moderations = ModerationResults.ofMatches(matches, matches, matches);
        matches.clear();

        assertEquals(List.of(match), moderations.hapMatches());
        assertEquals(List.of(match), moderations.piiMatches());
        assertEquals(List.of(match), moderations.graniteGuardianMatches());
        assertThrows(UnsupportedOperationException.class, moderations.hapMatches()::clear);
        assertThrows(UnsupportedOperationException.class, moderations.piiMatches()::clear);
        assertThrows(UnsupportedOperationException.class, moderations.graniteGuardianMatches()::clear);
    }

    @Test
    void should_serialize_all_text_generation_parameters_properties() {

        var EXPECTED = """
            {
                "decoding_method": "sample",
                "length_penalty": {
                    "decay_factor": 1.5,
                    "start_index": 3
                },
                "max_new_tokens": 200,
                "min_new_tokens": 10,
                "random_seed": 42,
                "stop_sequences": ["\\n\\n", "END"],
                "temperature": 0.7,
                "time_limit": 30000,
                "top_k": 50,
                "top_p": 0.9,
                "repetition_penalty": 1.2,
                "truncate_input_tokens": 1024,
                "return_options": {
                    "input_text": true,
                    "generated_text": true
                },
                "include_stop_sequence": true,
                "prompt_variables": {
                    "name": "Alice"
                }
            }""";

        var params = TextGenerationParameters.builder()
            .decodingMethod("sample")
            .lengthPenalty(1.5, 3)
            .maxNewTokens(200)
            .minNewTokens(10)
            .randomSeed(42)
            .stopSequences(List.of("\n\n", "END"))
            .temperature(0.7)
            .timeLimit(Duration.ofSeconds(30))
            .topK(50)
            .topP(0.9)
            .repetitionPenalty(1.2)
            .truncateInputTokens(1024)
            .returnOptions(ReturnOptions.builder().inputText(true).generatedText(true).build())
            .includeStopSequence(true)
            .promptVariables(Map.of("name", "Alice"))
            .build();

        JSONAssert.assertEquals(EXPECTED, Json.toJson(params), true);
    }

    @Test
    void should_round_trip_text_generation_parameters_single_value_properties() {

        var EXPECTED = """
            {
                "decoding_method": "sample",
                "max_new_tokens": 200,
                "min_new_tokens": 10,
                "random_seed": 42,
                "stop_sequences": ["\\n\\n", "END"],
                "temperature": 0.7,
                "top_k": 50,
                "top_p": 0.9,
                "repetition_penalty": 1.2,
                "truncate_input_tokens": 1024,
                "include_stop_sequence": true,
                "prompt_variables": {
                    "name": "Alice"
                }
            }""";

        var params = TextGenerationParameters.builder()
            .decodingMethod("sample")
            .maxNewTokens(200)
            .minNewTokens(10)
            .randomSeed(42)
            .stopSequences(List.of("\n\n", "END"))
            .temperature(0.7)
            .topK(50)
            .topP(0.9)
            .repetitionPenalty(1.2)
            .truncateInputTokens(1024)
            .includeStopSequence(true)
            .promptVariables(Map.of("name", "Alice"))
            .build();

        var json = Json.toJson(params);
        JSONAssert.assertEquals(EXPECTED, json, true);
        assertEquals(params, Json.fromJson(json, TextGenerationParameters.class));
    }

    @Test
    void should_not_reconstruct_length_penalty_from_json() {

        var params = TextGenerationParameters.builder().decodingMethod("sample").lengthPenalty(1.5, 3).build();

        var back = Json.fromJson(Json.toJson(params), TextGenerationParameters.class);

        assertEquals("sample", back.decodingMethod());
        assertNull(back.lengthPenalty());
    }

    @Test
    void should_serialize_all_moderation_properties() {

        var EXPECTED = """
            {
                "hap": {
                    "input": { "enabled": true, "threshold": 0.8 },
                    "output": { "enabled": true, "threshold": 0.9 },
                    "mask": { "remove_entity_value": true }
                },
                "pii": {
                    "input": { "enabled": true },
                    "output": { "enabled": false },
                    "mask": { "remove_entity_value": false }
                },
                "granite_guardian": {
                    "input": { "enabled": true, "threshold": 0.85 },
                    "mask": { "remove_entity_value": true }
                },
                "input_ranges": [
                    { "start": 0, "end": 50 },
                    { "start": 100, "end": 150 }
                ]
            }""";

        var moderation = Moderation.builder()
            .hap(TextModeration.of(0.8f), TextModeration.of(0.9f), true)
            .pii(true, false, false)
            .graniteGuardian(TextModeration.of(0.85f), true)
            .inputRanges(List.of(InputRanges.of(0, 50), InputRanges.of(100, 150)))
            .build();

        JSONAssert.assertEquals(EXPECTED, Json.toJson(moderation), true);
    }

    @Test
    void should_round_trip_moderation_input_ranges() {

        var EXPECTED = """
            {
                "input_ranges": [
                    { "start": 0, "end": 50 },
                    { "start": 100, "end": 150 }
                ]
            }""";

        var moderation = Moderation.builder().inputRanges(List.of(InputRanges.of(0, 50), InputRanges.of(100, 150))).build();

        var json = Json.toJson(moderation);
        JSONAssert.assertEquals(EXPECTED, json, true);
        assertEquals(moderation, Json.fromJson(json, Moderation.class));
    }

    @Test
    void should_not_reconstruct_hap_pii_granite_guardian_from_json() {

        var moderation = Moderation.builder()
            .hap(TextModeration.of(0.8f), TextModeration.of(0.9f), true)
            .pii(true, false, false)
            .graniteGuardian(TextModeration.of(0.85f), true)
            .inputRanges(List.of(InputRanges.of(0, 50)))
            .build();

        var back = Json.fromJson(Json.toJson(moderation), Moderation.class);

        assertNull(back.hap());
        assertNull(back.pii());
        assertNull(back.graniteGuardian());
        assertEquals(List.of(InputRanges.of(0, 50)), back.inputRanges());
    }
}
