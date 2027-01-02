/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import com.ibm.watsonx.ai.core.Json;

public class DeploymentResourceRoundTripTest {

    static final String DEPLOYMENT_JSON = """
        {
            "metadata": {
                "id": "6213cf1-252f-424b-b52d-5cdd9814956c",
                "created_at": "2023-05-02T16:27:51Z",
                "rev": "5",
                "owner": "user-12345",
                "modified_at": "2023-05-05T10:15:30Z",
                "parent_id": "parent-abc",
                "name": "text_classification",
                "description": "Classification prompt tuned model deployment",
                "tags": ["classification", "nlp", "production"],
                "commit_info": {
                    "committed_at": "2023-05-03T09:00:00Z",
                    "commit_message": "Initial deployment commit"
                },
                "space_id": "3fc54cf1-252f-424b-b52d-5cdd9814987f",
                "project_id": "12ac4cf1-252f-424b-b52d-5cdd9814987f"
            },
            "entity": {
                "online": {
                    "parameters": {
                        "serving_name": "text_classification_deploy",
                        "batch_size": 16
                    }
                },
                "custom": {
                    "env": "production",
                    "team": "nlp"
                },
                "prompt_template": {
                    "id": "template-123"
                },
                "hardware_spec": {
                    "id": "hw-456",
                    "rev": "2",
                    "name": "gpu_m",
                    "num_nodes": 2
                },
                "hardware_request": {
                    "size": "gpu_m",
                    "num_nodes": 2
                },
                "asset": {
                    "id": "4cedab6d-e8e4-4214-b81a-2ddb122db2ab",
                    "rev": "3",
                    "resource_key": "f52fe20c-a1fe-4e54-9b78-6bf2ff61b455"
                },
                "base_model_id": "google/flan-ul2",
                "deployed_asset_type": "prompt_tune",
                "verbalizer": "classification_verbalizer",
                "status": {
                    "state": "ready",
                    "message": {
                        "level": "info",
                        "text": "The deployment is successful"
                    },
                    "failure": {
                        "trace": "3fd543d2-36e0-4f83-9be3-5c6dd498af4f",
                        "errors": [
                            {
                                "code": "missing_field",
                                "message": "The 'name' field is required.",
                                "more_info": "https://cloud.ibm.com/apidocs/machine-learning#models-get",
                                "target": {
                                    "type": "field",
                                    "name": "name"
                                }
                            }
                        ]
                    },
                    "inference": [
                        {
                            "url": "https://ml.cloud.ibm.com/ml/v1/deployments/abc123/text/generation",
                            "sse": false,
                            "uses_serving_name": true
                        },
                        {
                            "url": "https://ml.cloud.ibm.com/ml/v1/deployments/abc123/text/generation_stream",
                            "sse": true,
                            "uses_serving_name": true
                        }
                    ]
                },
                "tooling": {
                    "tool": "custom-ui",
                    "version": "1.2.3"
                }
            }
        }""";

    @Test
    void should_round_trip_deployment_resource_with_every_nested_field() throws Exception {

        var resource = Json.fromJson(DEPLOYMENT_JSON, DeploymentResource.class);

        assertEquals("6213cf1-252f-424b-b52d-5cdd9814956c", resource.metadata().id());
        assertEquals("nlp", resource.entity().custom().get("team"));
        assertEquals(16, resource.entity().online().parameters().get("batch_size"));
        assertEquals("missing_field", resource.entity().status().failure().errors().get(0).code());
        assertEquals(2, resource.entity().status().inference().size());
        assertThrows(UnsupportedOperationException.class, () -> resource.metadata().tags().add("changed"));
        assertThrows(UnsupportedOperationException.class, () -> resource.entity().tooling().put("changed", "changed"));

        var json = Json.toJson(resource);
        JSONAssert.assertEquals(DEPLOYMENT_JSON, json, true);
        assertEquals(resource, Json.fromJson(json, DeploymentResource.class));
    }

    @Test
    void should_round_trip_activation_setting_and_scope() throws Exception {
        var request = FindByIdRequest.builder().deploymentId("deployment").projectId("project").spaceId("space")
            .transactionId("transaction").attemptActivation(false).build();
        var json = Json.toJson(request);
        JSONAssert.assertEquals("""
            {"deployment_id": "deployment", "project_id": "project", "space_id": "space", "transaction_id": "transaction",
                "attempt_activation": false}
            """, json, true);
        assertEquals(request, Json.fromJson(json, FindByIdRequest.class));
    }

    @Test
    void should_round_trip_legacy_serving_urls() throws Exception {
        var expected = """
            {"state": "ready", "serving_urls": ["https://example.invalid/legacy-scoring"]}
            """;
        var urls = List.of("https://example.invalid/legacy-scoring");
        var status = new DeploymentResource.DeploymentStatus("ready", null, null, null, urls);
        var json = Json.toJson(status);
        JSONAssert.assertEquals(expected, json, true);
        var restored = Json.fromJson(json, DeploymentResource.DeploymentStatus.class);
        assertEquals(status, restored);
        assertEquals(urls, restored.inferenceUrls());
        assertThrows(UnsupportedOperationException.class, () -> restored.inferenceUrls().clear());
    }

}
