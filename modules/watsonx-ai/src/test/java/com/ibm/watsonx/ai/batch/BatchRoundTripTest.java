/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.batch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import com.ibm.watsonx.ai.core.Json;
import com.ibm.watsonx.ai.core.spi.json.TypeToken;

public class BatchRoundTripTest {

    private static final String BATCH_JSON = """
        {
            "id": "batch-id",
            "object": "batch",
            "endpoint": "/v1/chat/completions",
            "input_file_id": "input-id",
            "completion_window": "24h",
            "status": "completed",
            "output_file_id": "output-id",
            "error_file_id": "error-id",
            "created_at": 1735689600000,
            "in_progress_at": 1735689601000,
            "finalizing_at": 1735689602000,
            "completed_at": 1735689603000,
            "request_counts": {"total": 2, "completed": 1, "failed": 1},
            "errors": {"object": "list", "data": [{"code": "invalid_request", "message": "Missing model", "param": "model", "line": 2}]},
            "metadata": {"job": "example"}
        }
        """;

    @Test
    void should_round_trip_batch_details() {
        var batch = Json.fromJson(BATCH_JSON, BatchData.class);
        assertEquals("completed", batch.status());
        assertEquals(new BatchData.RequestCounts(2, 1, 1), batch.requestCounts());
        assertEquals(2, batch.errors().data().get(0).line());

        var json = Json.toJson(batch);
        JSONAssert.assertEquals(BATCH_JSON, json, true);
        assertEquals(batch, Json.fromJson(json, BatchData.class));
    }

    @Test
    void should_round_trip_a_page_of_batches() {
        var expected = """
            {"object": "list", "data": [%s], "first_id": "batch-id", "last_id": "batch-id", "has_more": true}
            """.formatted(BATCH_JSON);
        var page = new BatchListResponse("list", List.of(Json.fromJson(BATCH_JSON, BatchData.class)), "batch-id", "batch-id", true);

        var json = Json.toJson(page);
        JSONAssert.assertEquals(expected, json, true);
        assertEquals(page, Json.fromJson(json, BatchListResponse.class));
    }

    @Test
    void should_round_trip_a_batch_result_with_a_typed_response_body() {
        var result = new BatchResult<>("batch-result", "item-1", new BatchResult.Response<>(200, "request-id", "done"), 1735689603000L);
        var json = Json.toJson(result);

        JSONAssert.assertEquals("""
            {
                "id": "batch-result",
                "custom_id": "item-1",
                "response": {"status_code": 200, "request_id": "request-id", "body": "done"},
                "processed_at": 1735689603000
            }
            """, json, true);
        TypeToken<BatchResult<String>> resultType = TypeToken.parameterizedOf(BatchResult.class, String.class);
        assertEquals(result, Json.fromJson(json, resultType));
    }

    @Test
    void should_round_trip_batch_output_with_details_and_typed_results() {
        var batch = Json.fromJson(BATCH_JSON, BatchData.class);
        var result = new BatchResult<>("batch-result", "item-1", new BatchResult.Response<>(200, "request-id", "done"), 1735689603000L);
        var results = new ArrayList<>(List.of(result));
        var output = new BatchOutput<>(batch, results);
        results.clear();

        var json = Json.toJson(output);
        JSONAssert.assertEquals("""
            {"batch":%s,"results":[
                {"id":"batch-result","custom_id":"item-1","response":{"status_code":200,"request_id":"request-id","body":"done"},
                 "processed_at":1735689603000}
            ]}
            """.formatted(BATCH_JSON), json, true);
        TypeToken<BatchOutput<String>> type = TypeToken.parameterizedOf(BatchOutput.class, String.class);
        assertEquals(output, Json.fromJson(json, type));
        assertThrows(UnsupportedOperationException.class, () -> output.results().clear());
    }

    @Test
    void should_round_trip_batch_create_request_with_mapped_fields_only() throws Exception {

        var EXPECTED = """
            {
                "input_file_id": "file-abc123",
                "endpoint": "/v1/chat/completions",
                "completion_window": "24h",
                "metadata": {
                    "batch_name": "nightly-run"
                }
            }""";

        var request = BatchCreateRequest.builder()
            .inputFileId("file-abc123")
            .endpoint("/v1/chat/completions")
            .completionWindow("24h")
            .metadata(Map.of("batch_name", "nightly-run"))
            .build();

        var json = Json.toJson(request);
        JSONAssert.assertEquals(EXPECTED, json, true);

        var roundTrip = Json.fromJson(json, BatchCreateRequest.class);
        assertEquals(request, roundTrip);
    }

    @Test
    void should_not_serialize_project_space_transaction_id_or_unmapped_fields() throws Exception {

        var EXPECTED = """
            {
                "input_file_id": "file-abc123",
                "endpoint": "/v1/chat/completions",
                "completion_window": "24h"
            }""";

        var request = BatchCreateRequest.builder()
            .projectId("p1")
            .spaceId("s1")
            .transactionId("t1")
            .inputFileId("file-abc123")
            .endpoint("/v1/chat/completions")
            .completionWindow("24h")
            .removeUploadedFile(true)
            .removeOutputFile(true)
            .timeout(Duration.ofMinutes(30))
            .build();

        JSONAssert.assertEquals(EXPECTED, Json.toJson(request), true);
    }

    @Test
    void should_snapshot_nested_metadata_collections() {
        var values = new ArrayList<>(List.of("original"));
        var properties = new LinkedHashMap<String, Object>();
        properties.put("values", values);
        var snapshot = BatchCreateRequest.builder().metadata(properties).build().metadata();

        values.add("later");
        properties.clear();

        assertEquals(Map.of("values", List.of("original")), snapshot);
        assertThrows(UnsupportedOperationException.class, () -> ((List<?>) snapshot.get("values")).clear());
        assertThrows(UnsupportedOperationException.class, snapshot::clear);
    }

}
