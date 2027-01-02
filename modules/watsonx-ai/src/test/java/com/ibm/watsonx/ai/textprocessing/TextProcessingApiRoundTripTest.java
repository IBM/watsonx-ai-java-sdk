/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.textprocessing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import com.ibm.watsonx.ai.core.Json;
import com.ibm.watsonx.ai.textprocessing.schema.cluster.ClusterSchemaRequest;
import com.ibm.watsonx.ai.textprocessing.schema.cluster.ClusterSchemaResponse;
import com.ibm.watsonx.ai.textprocessing.schema.create.CreateSchemaRequest;
import com.ibm.watsonx.ai.textprocessing.schema.create.CreateSchemaResponse;
import com.ibm.watsonx.ai.textprocessing.schema.improve.ImproveSchemaRequest;
import com.ibm.watsonx.ai.textprocessing.schema.improve.ImproveSchemaResponse;
import com.ibm.watsonx.ai.textprocessing.schema.merge.MergeSchemaRequest;
import com.ibm.watsonx.ai.textprocessing.schema.merge.MergeSchemaResponse;
import com.ibm.watsonx.ai.textprocessing.textclassification.TextClassificationRequest;
import com.ibm.watsonx.ai.textprocessing.textclassification.TextClassificationResponse;
import com.ibm.watsonx.ai.textprocessing.textextraction.TextExtractionRequest;
import com.ibm.watsonx.ai.textprocessing.textextraction.TextExtractionResponse;

public class TextProcessingApiRoundTripTest {

    private static final String METADATA = """
        {"id": "job-id", "created_at": "2026-12-01T12:00:00Z", "modified_at": "2026-12-01T12:01:00Z", "project_id": "project-id"}
        """;

    private static final String SCHEMA = """
        {"document_type": "Invoice", "fields": {"amount": {"description": "Total amount", "example": "45.00"}}}
        """;

    private static final String GROUNDING_HINTS = """
        {"fields": {"amount": {"normalized_bbox": [0.125, 0.25, 0.5, 0.75], "page_number": 1}}}
        """;

    @Test
    void should_round_trip_cluster_schema_request() {
        var request = roundTrip("""
            {
                "project_id": "project-id",
                "parameters": {"schemas": [{"document_name": "invoice.pdf", "schema": %s}],
                    "semantic_config": {"default_model_name": "semantic-model"}}
            }
            """.formatted(SCHEMA), ClusterSchemaRequest.class);

        assertEquals("invoice.pdf", request.parameters().schemas().get(0).documentName());
    }

    @Test
    void should_round_trip_create_schema_request() {
        var request = roundTrip("""
            {
                "project_id": "project-id",
                "document_reference": {"type": "container", "location": {"path": "invoice.pdf"}},
                "parameters": {"mode": "high_quality", "enable_grounding": true,
                    "semantic_config": {"default_model_name": "semantic-model"}}
            }
            """, CreateSchemaRequest.class);

        assertEquals("invoice.pdf", request.documentReference().location().path());
    }

    @Test
    void should_round_trip_improve_schema_request() {
        var request = roundTrip("""
            {"project_id": "project-id", "parameters": {"schema": %s, "semantic_config": {"default_model_name": "semantic-model"}}}
            """.formatted(SCHEMA), ImproveSchemaRequest.class);

        assertEquals("Invoice", request.parameters().schema().documentType());
    }

    @Test
    void should_round_trip_merge_schema_request() {
        var request = roundTrip("""
            {"project_id": "project-id", "parameters": {"schemas": [%s], "semantic_config": {"default_model_name": "semantic-model"}}}
            """.formatted(SCHEMA), MergeSchemaRequest.class);

        assertEquals("Invoice", request.parameters().schemas().get(0).documentType());
    }

    @Test
    void should_round_trip_text_classification_request() {
        var request = roundTrip("""
            {
                "project_id": "project-id",
                "document_reference": {"type": "container", "location": {"path": "invoice.pdf"}},
                "parameters": {"classification_mode": "exact", "semantic_config": {"schemas": [%s]}},
                "custom": {"job": "example"}
            }
            """.formatted(SCHEMA), TextClassificationRequest.class);

        assertEquals("exact", request.parameters().classificationMode());
    }

    @Test
    void should_round_trip_text_extraction_request() {
        var request = roundTrip("""
            {
                "project_id": "project-id",
                "document_reference": {"type": "container", "location": {"path": "invoice.pdf"}},
                "results_reference": {"type": "container", "location": {"path": "output/"}},
                "parameters": {"requested_outputs": ["plain_text", "tables_json"], "output_tokens_and_bbox": true,
                    "semantic_config": {"schemas": [%s]}},
                "custom": {"job": "example"}
            }
            """.formatted(SCHEMA), TextExtractionRequest.class);

        assertEquals(List.of("plain_text", "tables_json"), request.parameters().requestedOutputs());
        assertEquals(Boolean.TRUE, request.parameters().outputTokensAndBbox());
    }

    @Test
    void should_round_trip_cluster_schema_response() {
        var response = roundTrip("""
            {
                "metadata": %s,
                "entity": {
                    "parameters": {"schemas": [{"document_name": "invoice.pdf", "schema": %s}],
                        "semantic_config": {"default_model_name": "semantic-model"}},
                    "results": {
                        "status": "completed",
                        "running_at": "2026-12-01T12:00:10Z",
                        "completed_at": "2026-12-01T12:01:00Z",
                        "schemas": [[{"document_name": "invoice.pdf", "schema": %s}]]
                    }
                }
            }
            """.formatted(METADATA, SCHEMA, SCHEMA), ClusterSchemaResponse.class);

        assertEquals("Invoice", response.entity().results().schemas().get(0).get(0).schema().documentType());
        assertEquals("semantic-model", response.entity().parameters().semanticConfig().defaultModelName());
    }

    @Test
    void should_round_trip_create_schema_response() {
        var response = roundTrip("""
            {
                "metadata": %s,
                "entity": {
                    "document_reference": {"type": "connection_asset", "connection": {"id": "connection-id"},
                        "location": {"file_name": "invoice.pdf", "bucket": "documents"}},
                    "parameters": {"mode": "high_quality", "ocr_mode": "forced", "auto_rotation_correction": true,
                        "languages": ["en"], "additional_prompt_instructions": "Read the total", "enable_grounding": true,
                        "max_pages_to_process": 2, "semantic_config": {"default_model_name": "semantic-model"}},
                    "results": {
                        "status": "completed",
                        "running_at": "2026-12-01T12:00:10Z",
                        "completed_at": "2026-12-01T12:01:00Z",
                        "number_pages_processed": 2,
                        "total_pages": 2,
                        "schema": %s,
                        "grounding_hints": %s
                    }
                }
            }
            """.formatted(METADATA, SCHEMA, GROUNDING_HINTS), CreateSchemaResponse.class);

        assertEquals("invoice.pdf", response.entity().documentReference().location().fileName());
        assertEquals(2, response.entity().results().numberPagesProcessed());
    }

    @Test
    void should_round_trip_a_failed_schema_response_with_error_details() {
        var response = roundTrip("""
            {
                "metadata": %s,
                "entity": {
                    "results": {
                        "status": "failed",
                        "number_pages_processed": 0,
                        "error": {"code": "invalid_document", "message": "Cannot process document", "more_info": "Use a PDF file"}
                    }
                }
            }
            """.formatted(METADATA), CreateSchemaResponse.class);

        assertEquals("invalid_document", response.entity().results().error().code());
    }

    @Test
    void should_round_trip_improve_schema_response() {
        var response = roundTrip("""
            {
                "metadata": %s,
                "entity": {
                    "parameters": {"schema": %s, "semantic_config": {"default_model_name": "semantic-model"}},
                    "results": {
                        "status": "completed",
                        "running_at": "2026-12-01T12:00:10Z",
                        "completed_at": "2026-12-01T12:01:00Z",
                        "schema": %s,
                        "grounding_hints": %s
                    }
                }
            }
            """.formatted(METADATA, SCHEMA, SCHEMA, GROUNDING_HINTS), ImproveSchemaResponse.class);

        assertEquals("Invoice", response.entity().parameters().schema().documentType());
        assertEquals("Invoice", response.entity().results().schema().documentType());
    }

    @Test
    void should_round_trip_merge_schema_response() {
        var response = roundTrip("""
            {
                "metadata": %s,
                "entity": {
                    "parameters": {"schemas": [%s], "semantic_config": {"default_model_name": "semantic-model"}},
                    "results": {
                        "status": "completed",
                        "running_at": "2026-12-01T12:00:10Z",
                        "completed_at": "2026-12-01T12:01:00Z",
                        "schema": %s,
                        "grounding_hints": %s
                    }
                }
            }
            """.formatted(METADATA, SCHEMA, SCHEMA, GROUNDING_HINTS), MergeSchemaResponse.class);

        assertEquals(1, response.entity().parameters().schemas().size());
        assertEquals("Invoice", response.entity().results().schema().documentType());
    }

    @Test
    void should_round_trip_text_classification_response() {
        var response = roundTrip("""
            {
                "metadata": %s,
                "entity": {
                    "document_reference": {"type": "container", "location": {"path": "invoice.pdf"}},
                    "parameters": {"ocr_mode": "forced", "classification_mode": "exact",
                        "auto_rotation_correction": true, "languages": ["en"],
                        "semantic_config": {"default_model_name": "semantic-model", "schemas": [%s]}},
                    "results": {
                        "status": "completed",
                        "running_at": "2026-12-01T12:00:10Z",
                        "completed_at": "2026-12-01T12:01:00Z",
                        "document_classified": true,
                        "document_type": "Invoice"
                    },
                    "custom": {"job": "example"}
                }
            }
            """.formatted(METADATA, SCHEMA), TextClassificationResponse.class);

        assertEquals("Invoice", response.entity().results().documentType());
        assertEquals(true, response.entity().results().documentClassified());
    }

    @Test
    void should_round_trip_text_extraction_response() {
        var response = roundTrip("""
            {
                "metadata": %s,
                "entity": {
                    "document_reference": {"type": "container", "location": {"path": "invoice.pdf"}},
                    "results_reference": {"type": "container", "location": {"path": "output/"}},
                    "parameters": {"requested_outputs": ["text"], "mode": "standard", "ocr_mode": "forced", "languages": ["en"],
                        "auto_rotation_correction": true, "create_embedded_images": "enabled_text", "output_dpi": 144, "output_tokens": true,
                        "kvp_mode": "generic_with_semantic", "semantic_config": {"default_model_name": "semantic-model", "schemas": [%s]}},
                    "results": {
                        "status": "completed",
                        "number_pages_processed": 2,
                        "running_at": "2026-12-01T12:00:10Z",
                        "completed_at": "2026-12-01T12:01:00Z",
                        "total_pages": 2,
                        "location": ["output/invoice.txt"]
                    },
                    "custom": {"job": "example"}
                }
            }
            """.formatted(METADATA, SCHEMA), TextExtractionResponse.class);

        assertEquals("output/", response.entity().resultsReference().location().path());
        assertEquals(List.of("output/invoice.txt"), response.entity().results().location());
    }

    private static <T> T roundTrip(String expected, Class<T> type) {
        var response = Json.fromJson(expected, type);
        var json = Json.toJson(response);
        JSONAssert.assertEquals(expected, json, true);
        assertEquals(response, Json.fromJson(json, type));
        return response;
    }
}
