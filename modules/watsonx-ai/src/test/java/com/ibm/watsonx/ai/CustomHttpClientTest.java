/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai;

import static com.ibm.watsonx.ai.utils.Utils.getFieldValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.Mockito.mock;
import java.net.http.HttpClient;
import java.util.stream.Stream;
import org.junit.jupiter.api.condition.DisabledInNativeImage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import com.ibm.watsonx.ai.batch.BatchService;
import com.ibm.watsonx.ai.chat.ChatService;
import com.ibm.watsonx.ai.core.provider.HttpClientProvider;
import com.ibm.watsonx.ai.deployment.DeploymentService;
import com.ibm.watsonx.ai.detection.DetectionService;
import com.ibm.watsonx.ai.embedding.EmbeddingService;
import com.ibm.watsonx.ai.file.FileService;
import com.ibm.watsonx.ai.foundationmodel.FoundationModelService;
import com.ibm.watsonx.ai.gateway.chat.ModelGatewayChatService;
import com.ibm.watsonx.ai.gateway.embedding.ModelGatewayEmbeddingService;
import com.ibm.watsonx.ai.gateway.image.ModelGatewayImageService;
import com.ibm.watsonx.ai.rerank.RerankService;
import com.ibm.watsonx.ai.textgeneration.TextGenerationService;
import com.ibm.watsonx.ai.textprocessing.CosReference;
import com.ibm.watsonx.ai.textprocessing.schema.create.CreateSchemaService;
import com.ibm.watsonx.ai.textprocessing.schema.improve.ImproveSchemaService;
import com.ibm.watsonx.ai.textprocessing.schema.merge.MergeSchemaService;
import com.ibm.watsonx.ai.textprocessing.textclassification.TextClassificationService;
import com.ibm.watsonx.ai.textprocessing.textextraction.TextExtractionService;
import com.ibm.watsonx.ai.project.ProjectService;
import com.ibm.watsonx.ai.timeseries.TimeSeriesService;
import com.ibm.watsonx.ai.tokenization.TokenizationService;
import com.ibm.watsonx.ai.tool.ToolService;

@Isolated()
@DisabledInNativeImage
public class CustomHttpClientTest {

    @Test
    void should_use_custom_http_client_for_chat_service() throws Exception {

        HttpClient customClient = HttpClient.newHttpClient();
        ChatService chatService = ChatService.builder()
            .baseUrl("https://localhost")
            .modelId("modelId")
            .apiKey("apiKey")
            .projectId("projectId")
            .httpClient(customClient)
            .build();

        Object restclient = getFieldValue(chatService, "client");
        assertEquals(customClient, getFieldValue(restclient, "httpClient"));
        Object authenticator = getFieldValue(restclient, "authenticator");
        Object iamRestClient = getFieldValue(authenticator, "client");
        assertSame(customClient, getFieldValue(iamRestClient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(restclient, "httpClient"));

        Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
        assertEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(syncHttpClient, "delegate"));

        Object asyncHttpClient = getFieldValue(restclient, "asyncHttpClient");
        assertEquals(customClient, getFieldValue(asyncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(asyncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(asyncHttpClient, "delegate"));
    }

    @Test
    void should_use_default_http_client_for_chat_service() throws Exception {

        Stream.of(true, false).forEach(verifySsl -> {

            try {

                HttpClient customClient = HttpClient.newHttpClient();
                ChatService chatService = ChatService.builder()
                    .baseUrl("https://localhost")
                    .modelId("modelId")
                    .apiKey("apiKey")
                    .projectId("projectId")
                    .verifySsl(verifySsl)
                    .build();

                Object restclient = getFieldValue(chatService, "client");
                assertNotEquals(customClient, getFieldValue(restclient, "httpClient"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(restclient, "httpClient"));

                Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
                assertNotEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(syncHttpClient, "delegate"));

                Object asyncHttpClient = getFieldValue(restclient, "asyncHttpClient");
                assertNotEquals(customClient, getFieldValue(asyncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(asyncHttpClient, "delegate"));

            } catch (Exception e) {
                fail(e);
            }
        });
    }

    @Test
    void should_use_custom_http_client_for_model_gateway_service() throws Exception {

        HttpClient customClient = HttpClient.newHttpClient();
        ModelGatewayChatService modelGatewayChatService = ModelGatewayChatService.builder()
            .baseUrl("https://localhost")
            .modelId("modelId")
            .apiKey("apiKey")
            .httpClient(customClient)
            .build();

        Object restclient = getFieldValue(modelGatewayChatService, "client");
        assertEquals(customClient, getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(restclient, "httpClient"));

        Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
        assertEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(syncHttpClient, "delegate"));

        Object asyncHttpClient = getFieldValue(restclient, "asyncHttpClient");
        assertEquals(customClient, getFieldValue(asyncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(asyncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(asyncHttpClient, "delegate"));
    }

    @Test
    void should_use_default_http_client_for_model_gateway_service() throws Exception {

        Stream.of(true, false).forEach(verifySsl -> {

            try {

                HttpClient customClient = HttpClient.newHttpClient();
                ModelGatewayChatService modelGatewayChatService = ModelGatewayChatService.builder()
                    .baseUrl("https://localhost")
                    .modelId("modelId")
                    .apiKey("apiKey")
                    .verifySsl(verifySsl)
                    .build();

                Object restclient = getFieldValue(modelGatewayChatService, "client");
                assertNotEquals(customClient, getFieldValue(restclient, "httpClient"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(restclient, "httpClient"));

                Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
                assertNotEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(syncHttpClient, "delegate"));

                Object asyncHttpClient = getFieldValue(restclient, "asyncHttpClient");
                assertNotEquals(customClient, getFieldValue(asyncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(asyncHttpClient, "delegate"));

            } catch (Exception e) {
                fail(e);
            }
        });
    }

    @Test
    void should_use_custom_http_client_for_deployment_service() throws Exception {

        HttpClient customClient = HttpClient.newHttpClient();
        DeploymentService deploymentService = DeploymentService.builder()
            .baseUrl("https://localhost")
            .apiKey("apiKey")
            .httpClient(customClient)
            .build();

        Object restclient = getFieldValue(deploymentService, "client");
        assertEquals(customClient, getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(restclient, "httpClient"));

        Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
        assertEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(syncHttpClient, "delegate"));

        Object asyncHttpClient = getFieldValue(restclient, "asyncHttpClient");
        assertEquals(customClient, getFieldValue(asyncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(asyncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(asyncHttpClient, "delegate"));
    }

    @Test
    void should_use_default_http_client_for_deployment_service() throws Exception {

        Stream.of(true, false).forEach(verifySsl -> {

            try {

                HttpClient customClient = HttpClient.newHttpClient();
                DeploymentService deploymentService = DeploymentService.builder()
                    .baseUrl("https://localhost")
                    .apiKey("apiKey")
                    .verifySsl(verifySsl)
                    .build();

                Object restclient = getFieldValue(deploymentService, "client");
                assertNotEquals(customClient, getFieldValue(restclient, "httpClient"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(restclient, "httpClient"));

                Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
                assertNotEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(syncHttpClient, "delegate"));

                Object asyncHttpClient = getFieldValue(restclient, "asyncHttpClient");
                assertNotEquals(customClient, getFieldValue(asyncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(asyncHttpClient, "delegate"));

            } catch (Exception e) {
                fail(e);
            }
        });
    }

    @Test
    void should_use_custom_http_client_for_detection_service() throws Exception {

        HttpClient customClient = HttpClient.newHttpClient();
        DetectionService detectionService = DetectionService.builder()
            .baseUrl("https://localhost")
            .apiKey("apiKey")
            .projectId("projectId")
            .httpClient(customClient)
            .build();

        Object restclient = getFieldValue(detectionService, "client");
        assertEquals(customClient, getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(restclient, "httpClient"));

        Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
        assertEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(syncHttpClient, "delegate"));
    }

    @Test
    void should_use_default_http_client_for_detection_service() throws Exception {

        Stream.of(true, false).forEach(verifySsl -> {

            try {

                HttpClient customClient = HttpClient.newHttpClient();
                DetectionService detectionService = DetectionService.builder()
                    .baseUrl("https://localhost")
                    .apiKey("apiKey")
                    .projectId("projectId")
                    .verifySsl(verifySsl)
                    .build();

                Object restclient = getFieldValue(detectionService, "client");
                assertNotEquals(customClient, getFieldValue(restclient, "httpClient"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(restclient, "httpClient"));

                Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
                assertNotEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(syncHttpClient, "delegate"));

            } catch (Exception e) {
                fail(e);
            }
        });
    }

    @Test
    void should_use_custom_http_client_for_embedding_service() throws Exception {

        HttpClient customClient = HttpClient.newHttpClient();
        EmbeddingService embeddingService = EmbeddingService.builder()
            .baseUrl("https://localhost")
            .modelId("modelId")
            .apiKey("apiKey")
            .projectId("projectId")
            .httpClient(customClient)
            .build();

        Object restclient = getFieldValue(embeddingService, "client");
        assertEquals(customClient, getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(restclient, "httpClient"));

        Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
        assertEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(syncHttpClient, "delegate"));

        Object asyncCosHttpClient = getFieldValue(restclient, "asyncHttpClient");
        assertEquals(customClient, getFieldValue(asyncCosHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(asyncCosHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(asyncCosHttpClient, "delegate"));
    }

    @Test
    void should_use_default_http_client_for_embedding_service() throws Exception {

        Stream.of(true, false).forEach(verifySsl -> {

            try {

                HttpClient customClient = HttpClient.newHttpClient();
                EmbeddingService embeddingService = EmbeddingService.builder()
                    .baseUrl("https://localhost")
                    .modelId("modelId")
                    .apiKey("apiKey")
                    .projectId("projectId")
                    .verifySsl(verifySsl)
                    .build();

                Object restclient = getFieldValue(embeddingService, "client");
                assertNotEquals(customClient, getFieldValue(restclient, "httpClient"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(restclient, "httpClient"));

                Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
                assertNotEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(syncHttpClient, "delegate"));

                Object asyncHttpClient = getFieldValue(restclient, "asyncHttpClient");
                assertNotEquals(customClient, getFieldValue(asyncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(asyncHttpClient, "delegate"));

            } catch (Exception e) {
                fail(e);
            }
        });
    }

    @Test
    void should_use_custom_http_client_for_foundation_model_service() throws Exception {

        HttpClient customClient = HttpClient.newHttpClient();
        FoundationModelService foundationModelService = FoundationModelService.builder()
            .baseUrl("https://localhost")
            .apiKey("apiKey")
            .httpClient(customClient)
            .build();

        Object restclient = getFieldValue(foundationModelService, "client");
        assertEquals(customClient, getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(restclient, "httpClient"));

        Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
        assertEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(syncHttpClient, "delegate"));
    }

    @Test
    void should_use_default_http_client_for_foundation_model_service() throws Exception {

        Stream.of(true, false).forEach(verifySsl -> {

            try {

                HttpClient customClient = HttpClient.newHttpClient();
                FoundationModelService foundationModelService = FoundationModelService.builder()
                    .baseUrl("https://localhost")
                    .apiKey("apiKey")
                    .verifySsl(verifySsl)
                    .build();

                Object restclient = getFieldValue(foundationModelService, "client");
                assertNotEquals(customClient, getFieldValue(restclient, "httpClient"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(restclient, "httpClient"));

                Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
                assertNotEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(syncHttpClient, "delegate"));

            } catch (Exception e) {
                fail(e);
            }
        });
    }

    @Test
    void should_use_custom_http_client_for_rerank_service() throws Exception {

        HttpClient customClient = HttpClient.newHttpClient();
        RerankService rerankService = RerankService.builder()
            .baseUrl("https://localhost")
            .modelId("modelId")
            .apiKey("apiKey")
            .projectId("projectId")
            .httpClient(customClient)
            .build();

        Object restclient = getFieldValue(rerankService, "client");
        assertEquals(customClient, getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(restclient, "httpClient"));

        Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
        assertEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(syncHttpClient, "delegate"));
    }

    @Test
    void should_use_default_http_client_for_rerank_service() throws Exception {

        Stream.of(true, false).forEach(verifySsl -> {

            try {

                HttpClient customClient = HttpClient.newHttpClient();
                RerankService rerankService = RerankService.builder()
                    .baseUrl("https://localhost")
                    .modelId("modelId")
                    .apiKey("apiKey")
                    .projectId("projectId")
                    .verifySsl(verifySsl)
                    .build();

                Object restclient = getFieldValue(rerankService, "client");
                assertNotEquals(customClient, getFieldValue(restclient, "httpClient"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(restclient, "httpClient"));

                Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
                assertNotEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(syncHttpClient, "delegate"));

            } catch (Exception e) {
                fail(e);
            }
        });
    }

    @Test
    void should_use_custom_http_client_for_text_generation_service() throws Exception {

        HttpClient customClient = HttpClient.newHttpClient();
        TextGenerationService textGenerationService = TextGenerationService.builder()
            .baseUrl("https://localhost")
            .modelId("modelId")
            .apiKey("apiKey")
            .projectId("projectId")
            .httpClient(customClient)
            .build();

        Object restclient = getFieldValue(textGenerationService, "client");
        assertEquals(customClient, getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(restclient, "httpClient"));

        Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
        assertEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(syncHttpClient, "delegate"));

        Object asyncHttpClient = getFieldValue(restclient, "asyncHttpClient");
        assertEquals(customClient, getFieldValue(asyncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(asyncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(asyncHttpClient, "delegate"));

    }

    @Test
    void should_use_default_http_client_for_text_generation_service() throws Exception {

        Stream.of(true, false).forEach(verifySsl -> {

            try {

                HttpClient customClient = HttpClient.newHttpClient();
                TextGenerationService textGenerationService = TextGenerationService.builder()
                    .baseUrl("https://localhost")
                    .modelId("modelId")
                    .apiKey("apiKey")
                    .projectId("projectId")
                    .verifySsl(verifySsl)
                    .build();

                Object restclient = getFieldValue(textGenerationService, "client");
                assertNotEquals(customClient, getFieldValue(restclient, "httpClient"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(restclient, "httpClient"));

                Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
                assertNotEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(syncHttpClient, "delegate"));

                Object asyncHttpClient = getFieldValue(restclient, "asyncHttpClient");
                assertNotEquals(customClient, getFieldValue(asyncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(asyncHttpClient, "delegate"));

            } catch (Exception e) {
                fail(e);
            }
        });
    }

    @Test
    void should_use_custom_http_client_for_create_schema_service() throws Exception {

        HttpClient customClient = HttpClient.newHttpClient();
        CreateSchemaService createSchemaService = CreateSchemaService.builder()
            .baseUrl("https://localhost")
            .apiKey("apiKey")
            .projectId("projectId")
            .cosUrl("http://localhost")
            .documentReference(CosReference.of("connection_id", "bucket"))
            .httpClient(customClient)
            .build();

        Object restclient = getFieldValue(createSchemaService, "client");
        assertEquals(customClient, getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(restclient, "httpClient"));

        Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
        assertEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(syncHttpClient, "delegate"));

        Object syncCosHttpClient = getFieldValue(restclient, "syncCosHttpClient");
        assertEquals(customClient, getFieldValue(syncCosHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(syncCosHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(syncCosHttpClient, "delegate"));

        Object asyncCosHttpClient = getFieldValue(restclient, "asyncCosHttpClient");
        assertEquals(customClient, getFieldValue(asyncCosHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(asyncCosHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(asyncCosHttpClient, "delegate"));
    }

    @Test
    void should_use_default_http_client_for_create_schema_service() throws Exception {

        Stream.of(true, false).forEach(verifySsl -> {

            try {

                HttpClient customClient = HttpClient.newHttpClient();
                CreateSchemaService createSchemaService = CreateSchemaService.builder()
                    .baseUrl("https://localhost")
                    .apiKey("apiKey")
                    .projectId("projectId")
                    .cosUrl("http://localhost")
                    .verifySsl(verifySsl)
                    .documentReference(CosReference.of("connection_id", "bucket"))
                    .build();

                Object restclient = getFieldValue(createSchemaService, "client");
                assertNotEquals(customClient, getFieldValue(restclient, "httpClient"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(restclient, "httpClient"));

                Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
                assertNotEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(syncHttpClient, "delegate"));

                Object syncCosHttpClient = getFieldValue(restclient, "syncCosHttpClient");
                assertNotEquals(customClient, getFieldValue(syncCosHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(syncCosHttpClient, "delegate"));

                Object asyncCosHttpClient = getFieldValue(restclient, "asyncCosHttpClient");
                assertNotEquals(customClient, getFieldValue(asyncCosHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(asyncCosHttpClient, "delegate"));

            } catch (Exception e) {
                fail(e);
            }
        });
    }

    @Test
    void should_use_custom_http_client_for_improve_schema_service() throws Exception {

        HttpClient customClient = HttpClient.newHttpClient();
        ImproveSchemaService improveSchemaService = ImproveSchemaService.builder()
            .baseUrl("https://localhost")
            .apiKey("apiKey")
            .projectId("projectId")
            .httpClient(customClient)
            .build();

        Object restclient = getFieldValue(improveSchemaService, "client");
        assertEquals(customClient, getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(restclient, "httpClient"));

        Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
        assertEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(syncHttpClient, "delegate"));
    }

    @Test
    void should_use_default_http_client_for_improve_schema_service() throws Exception {

        Stream.of(true, false).forEach(verifySsl -> {

            try {

                HttpClient customClient = HttpClient.newHttpClient();
                ImproveSchemaService improveSchemaService = ImproveSchemaService.builder()
                    .baseUrl("https://localhost")
                    .apiKey("apiKey")
                    .projectId("projectId")
                    .verifySsl(verifySsl)
                    .build();

                Object restclient = getFieldValue(improveSchemaService, "client");
                assertNotEquals(customClient, getFieldValue(restclient, "httpClient"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(restclient, "httpClient"));

                Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
                assertNotEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(syncHttpClient, "delegate"));

            } catch (Exception e) {
                fail(e);
            }
        });
    }

    @Test
    void should_use_custom_http_client_for_merge_schema_service() throws Exception {

        HttpClient customClient = HttpClient.newHttpClient();
        MergeSchemaService mergeSchemaService = MergeSchemaService.builder()
            .baseUrl("https://localhost")
            .apiKey("apiKey")
            .projectId("projectId")
            .httpClient(customClient)
            .build();

        Object restclient = getFieldValue(mergeSchemaService, "client");
        assertEquals(customClient, getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(restclient, "httpClient"));

        Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
        assertEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(syncHttpClient, "delegate"));
    }

    @Test
    void should_use_default_http_client_for_merge_schema_service() throws Exception {

        Stream.of(true, false).forEach(verifySsl -> {

            try {

                HttpClient customClient = HttpClient.newHttpClient();
                MergeSchemaService mergeSchemaService = MergeSchemaService.builder()
                    .baseUrl("https://localhost")
                    .apiKey("apiKey")
                    .projectId("projectId")
                    .verifySsl(verifySsl)
                    .build();

                Object restclient = getFieldValue(mergeSchemaService, "client");
                assertNotEquals(customClient, getFieldValue(restclient, "httpClient"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(restclient, "httpClient"));

                Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
                assertNotEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(syncHttpClient, "delegate"));

            } catch (Exception e) {
                fail(e);
            }
        });
    }

    @Test
    void should_use_custom_http_client_for_text_classification_service() throws Exception {

        HttpClient customClient = HttpClient.newHttpClient();
        TextClassificationService textClassificationService = TextClassificationService.builder()
            .baseUrl("https://localhost")
            .apiKey("apiKey")
            .projectId("projectId")
            .cosUrl("http://localhost")
            .documentReference(CosReference.of("connection_id", "bucket"))
            .httpClient(customClient)
            .build();

        Object restclient = getFieldValue(textClassificationService, "client");
        assertEquals(customClient, getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(restclient, "httpClient"));

        Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
        assertEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(syncHttpClient, "delegate"));

        Object syncCosHttpClient = getFieldValue(restclient, "syncCosHttpClient");
        assertEquals(customClient, getFieldValue(syncCosHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(syncCosHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(syncCosHttpClient, "delegate"));

        Object asyncCosHttpClient = getFieldValue(restclient, "asyncCosHttpClient");
        assertEquals(customClient, getFieldValue(asyncCosHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(asyncCosHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(asyncCosHttpClient, "delegate"));
    }

    @Test
    void should_use_default_http_client_for_text_classification_service() throws Exception {

        Stream.of(true, false).forEach(verifySsl -> {

            try {

                HttpClient customClient = HttpClient.newHttpClient();
                TextClassificationService textClassificationService = TextClassificationService.builder()
                    .baseUrl("https://localhost")
                    .apiKey("apiKey")
                    .projectId("projectId")
                    .cosUrl("http://localhost")
                    .verifySsl(verifySsl)
                    .documentReference(CosReference.of("connection_id", "bucket"))
                    .build();

                Object restclient = getFieldValue(textClassificationService, "client");
                assertNotEquals(customClient, getFieldValue(restclient, "httpClient"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(restclient, "httpClient"));

                Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
                assertNotEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(syncHttpClient, "delegate"));

                Object syncCosHttpClient = getFieldValue(restclient, "syncCosHttpClient");
                assertNotEquals(customClient, getFieldValue(syncCosHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(syncCosHttpClient, "delegate"));

                Object asyncCosHttpClient = getFieldValue(restclient, "asyncCosHttpClient");
                assertNotEquals(customClient, getFieldValue(asyncCosHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(asyncCosHttpClient, "delegate"));

            } catch (Exception e) {
                fail(e);
            }
        });
    }

    @Test
    void should_use_custom_http_client_for_text_extraction_service() throws Exception {

        HttpClient customClient = HttpClient.newHttpClient();
        TextExtractionService textExtractionService = TextExtractionService.builder()
            .baseUrl("https://localhost")
            .apiKey("apiKey")
            .projectId("projectId")
            .cosUrl("http://localhost")
            .documentReference(CosReference.of("connection_id", "bucket"))
            .resultReference(CosReference.of("connection_id", "bucket"))
            .httpClient(customClient)
            .build();

        Object restclient = getFieldValue(textExtractionService, "client");
        assertEquals(customClient, getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(restclient, "httpClient"));

        Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
        assertEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(syncHttpClient, "delegate"));

        Object syncCosHttpClient = getFieldValue(restclient, "syncCosHttpClient");
        assertEquals(customClient, getFieldValue(syncCosHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(syncCosHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(syncCosHttpClient, "delegate"));

        Object asyncCosHttpClient = getFieldValue(restclient, "asyncCosHttpClient");
        assertEquals(customClient, getFieldValue(asyncCosHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(asyncCosHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(asyncCosHttpClient, "delegate"));
    }

    @Test
    void should_use_default_http_client_for_text_extraction_service() throws Exception {

        Stream.of(true, false).forEach(verifySsl -> {

            try {

                HttpClient customClient = HttpClient.newHttpClient();
                TextExtractionService textExtractionService = TextExtractionService.builder()
                    .baseUrl("https://localhost")
                    .apiKey("apiKey")
                    .projectId("projectId")
                    .cosUrl("http://localhost")
                    .verifySsl(verifySsl)
                    .documentReference(CosReference.of("connection_id", "bucket"))
                    .resultReference(CosReference.of("connection_id", "bucket"))
                    .build();

                Object restclient = getFieldValue(textExtractionService, "client");
                assertNotEquals(customClient, getFieldValue(restclient, "httpClient"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(restclient, "httpClient"));

                Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
                assertNotEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(syncHttpClient, "delegate"));

                Object syncCosHttpClient = getFieldValue(restclient, "syncCosHttpClient");
                assertNotEquals(customClient, getFieldValue(syncCosHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(syncCosHttpClient, "delegate"));

                Object asyncCosHttpClient = getFieldValue(restclient, "asyncCosHttpClient");
                assertNotEquals(customClient, getFieldValue(asyncCosHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(asyncCosHttpClient, "delegate"));

            } catch (Exception e) {
                fail(e);
            }
        });
    }

    @Test
    void should_use_custom_http_client_for_time_series_service() throws Exception {

        HttpClient customClient = HttpClient.newHttpClient();
        TimeSeriesService timeSeriesService = TimeSeriesService.builder()
            .baseUrl("https://localhost")
            .modelId("modelId")
            .apiKey("apiKey")
            .projectId("projectId")
            .httpClient(customClient)
            .build();

        Object restclient = getFieldValue(timeSeriesService, "client");
        assertEquals(customClient, getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(restclient, "httpClient"));

        Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
        assertEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(syncHttpClient, "delegate"));
    }

    @Test
    void should_use_default_http_client_for_time_series_service() throws Exception {

        Stream.of(true, false).forEach(verifySsl -> {

            try {

                HttpClient customClient = HttpClient.newHttpClient();
                TimeSeriesService timeSeriesService = TimeSeriesService.builder()
                    .baseUrl("https://localhost")
                    .modelId("modelId")
                    .apiKey("apiKey")
                    .projectId("projectId")
                    .verifySsl(verifySsl)
                    .build();

                Object restclient = getFieldValue(timeSeriesService, "client");
                assertNotEquals(customClient, getFieldValue(restclient, "httpClient"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(restclient, "httpClient"));

                Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
                assertNotEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(syncHttpClient, "delegate"));

            } catch (Exception e) {
                fail(e);
            }
        });
    }

    @Test
    void should_use_custom_http_client_for_file_service() throws Exception {

        HttpClient customClient = HttpClient.newHttpClient();
        FileService fileService = FileService.builder()
            .baseUrl("https://localhost")
            .apiKey("apiKey")
            .projectId("projectId")
            .httpClient(customClient)
            .build();

        Object restclient = getFieldValue(fileService, "client");
        assertEquals(customClient, getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(restclient, "httpClient"));

        Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
        assertEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(syncHttpClient, "delegate"));

        Object asyncHttpClient = getFieldValue(restclient, "asyncHttpClient");
        assertEquals(customClient, getFieldValue(asyncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(asyncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(asyncHttpClient, "delegate"));
    }

    @Test
    void should_use_default_http_client_for_file_service() throws Exception {

        Stream.of(true, false).forEach(verifySsl -> {

            try {

                HttpClient customClient = HttpClient.newHttpClient();
                FileService fileService = FileService.builder()
                    .baseUrl("https://localhost")
                    .apiKey("apiKey")
                    .projectId("projectId")
                    .verifySsl(verifySsl)
                    .build();

                Object restclient = getFieldValue(fileService, "client");
                assertNotEquals(customClient, getFieldValue(restclient, "httpClient"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(restclient, "httpClient"));

                Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
                assertNotEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(syncHttpClient, "delegate"));

                Object asyncHttpClient = getFieldValue(restclient, "asyncHttpClient");
                assertNotEquals(customClient, getFieldValue(asyncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(asyncHttpClient, "delegate"));

            } catch (Exception e) {
                fail(e);
            }
        });
    }

    @Test
    void should_use_custom_http_client_for_batch_service() throws Exception {

        var fileService = mock(FileService.class);
        HttpClient customClient = HttpClient.newHttpClient();
        BatchService batchService = BatchService.builder()
            .baseUrl("https://localhost")
            .apiKey("apiKey")
            .projectId("projectId")
            .httpClient(customClient)
            .endpoint("test")
            .fileService(fileService)
            .build();

        Object restclient = getFieldValue(batchService, "client");
        assertEquals(customClient, getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(restclient, "httpClient"));

        Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
        assertEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(syncHttpClient, "delegate"));
    }

    @Test
    void should_use_default_http_client_for_batch_service() throws Exception {

        var fileService = mock(FileService.class);
        Stream.of(true, false).forEach(verifySsl -> {

            try {

                HttpClient customClient = HttpClient.newHttpClient();
                BatchService batchService = BatchService.builder()
                    .baseUrl("https://localhost")
                    .apiKey("apiKey")
                    .projectId("projectId")
                    .verifySsl(verifySsl)
                    .endpoint("endpoint")
                    .fileService(fileService)
                    .build();

                Object restclient = getFieldValue(batchService, "client");
                assertNotEquals(customClient, getFieldValue(restclient, "httpClient"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(restclient, "httpClient"));

                Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
                assertNotEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(syncHttpClient, "delegate"));

            } catch (Exception e) {
                fail(e);
            }
        });
    }

    @Test
    void should_use_custom_http_client_for_tokenization_service() throws Exception {

        HttpClient customClient = HttpClient.newHttpClient();
        TokenizationService tokenizationService = TokenizationService.builder()
            .baseUrl("https://localhost")
            .modelId("modelId")
            .apiKey("apiKey")
            .projectId("projectId")
            .httpClient(customClient)
            .build();

        Object restclient = getFieldValue(tokenizationService, "client");
        assertEquals(customClient, getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(restclient, "httpClient"));

        Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
        assertEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(syncHttpClient, "delegate"));

        Object asyncHttpClient = getFieldValue(restclient, "asyncHttpClient");
        assertEquals(customClient, getFieldValue(asyncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(asyncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(asyncHttpClient, "delegate"));
    }

    @Test
    void should_use_default_http_client_for_tokenization_service() throws Exception {

        Stream.of(true, false).forEach(verifySsl -> {

            try {

                HttpClient customClient = HttpClient.newHttpClient();
                TokenizationService tokenizationService = TokenizationService.builder()
                    .baseUrl("https://localhost")
                    .modelId("modelId")
                    .apiKey("apiKey")
                    .projectId("projectId")
                    .verifySsl(verifySsl)
                    .build();

                Object restclient = getFieldValue(tokenizationService, "client");
                assertNotEquals(customClient, getFieldValue(restclient, "httpClient"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(restclient, "httpClient"));

                Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
                assertNotEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(syncHttpClient, "delegate"));

                Object asyncHttpClient = getFieldValue(restclient, "asyncHttpClient");
                assertNotEquals(customClient, getFieldValue(asyncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(asyncHttpClient, "delegate"));

            } catch (Exception e) {
                fail(e);
            }
        });
    }

    @Test
    void should_use_custom_http_client_for_tool_service() throws Exception {

        HttpClient customClient = HttpClient.newHttpClient();
        ToolService toolService = ToolService.builder()
            .baseUrl("https://localhost")
            .apiKey("apiKey")
            .httpClient(customClient)
            .build();

        Object restclient = getFieldValue(toolService, "client");
        assertEquals(customClient, getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(restclient, "httpClient"));

        Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
        assertEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(syncHttpClient, "delegate"));
    }

    @Test
    void should_use_default_http_client_for_tool_service() throws Exception {

        Stream.of(true, false).forEach(verifySsl -> {

            try {

                HttpClient customClient = HttpClient.newHttpClient();
                ToolService toolService = ToolService.builder()
                    .baseUrl("https://localhost")
                    .apiKey("apiKey")
                    .verifySsl(verifySsl)
                    .build();

                Object restclient = getFieldValue(toolService, "client");
                assertNotEquals(customClient, getFieldValue(restclient, "httpClient"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(restclient, "httpClient"));

                Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
                assertNotEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(syncHttpClient, "delegate"));

            } catch (Exception e) {
                fail(e);
            }
        });
    }

    @Test
    void should_use_custom_http_client_for_model_gateway_embedding_service() throws Exception {

        HttpClient customClient = HttpClient.newHttpClient();
        ModelGatewayEmbeddingService embeddingService = ModelGatewayEmbeddingService.builder()
            .baseUrl("https://localhost")
            .modelId("modelId")
            .apiKey("apiKey")
            .httpClient(customClient)
            .build();

        Object restclient = getFieldValue(embeddingService, "client");
        assertEquals(customClient, getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(restclient, "httpClient"));

        Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
        assertEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(syncHttpClient, "delegate"));
    }

    @Test
    void should_use_default_http_client_for_model_gateway_embedding_service() throws Exception {

        Stream.of(true, false).forEach(verifySsl -> {

            try {

                HttpClient customClient = HttpClient.newHttpClient();
                ModelGatewayEmbeddingService embeddingService = ModelGatewayEmbeddingService.builder()
                    .baseUrl("https://localhost")
                    .modelId("modelId")
                    .apiKey("apiKey")
                    .verifySsl(verifySsl)
                    .build();

                Object restclient = getFieldValue(embeddingService, "client");
                assertNotEquals(customClient, getFieldValue(restclient, "httpClient"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(restclient, "httpClient"));

                Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
                assertNotEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(syncHttpClient, "delegate"));

            } catch (Exception e) {
                fail(e);
            }
        });
    }

    @Test
    void should_use_custom_http_client_for_model_gateway_image_service() throws Exception {

        HttpClient customClient = HttpClient.newHttpClient();
        ModelGatewayImageService imageService = ModelGatewayImageService.builder()
            .baseUrl("https://localhost")
            .modelId("modelId")
            .apiKey("apiKey")
            .httpClient(customClient)
            .build();

        Object restclient = getFieldValue(imageService, "client");
        assertEquals(customClient, getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(restclient, "httpClient"));

        Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
        assertEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(syncHttpClient, "delegate"));
    }

    @Test
    void should_use_default_http_client_for_model_gateway_image_service() throws Exception {

        Stream.of(true, false).forEach(verifySsl -> {

            try {

                HttpClient customClient = HttpClient.newHttpClient();
                ModelGatewayImageService imageService = ModelGatewayImageService.builder()
                    .baseUrl("https://localhost")
                    .modelId("modelId")
                    .apiKey("apiKey")
                    .verifySsl(verifySsl)
                    .build();

                Object restclient = getFieldValue(imageService, "client");
                assertNotEquals(customClient, getFieldValue(restclient, "httpClient"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(restclient, "httpClient"));

                Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
                assertNotEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(syncHttpClient, "delegate"));

            } catch (Exception e) {
                fail(e);
            }
        });
    }

    @Test
    void should_use_custom_http_client_for_watsonx_project_service() throws Exception {

        HttpClient customClient = HttpClient.newHttpClient();
        ProjectService projectService = ProjectService.builder()
            .baseUrl("https://api.dataplatform.cloud.ibm.com")
            .apiKey("apiKey")
            .httpClient(customClient)
            .build();

        Object restclient = getFieldValue(projectService, "client");
        assertEquals(customClient, getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(restclient, "httpClient"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(restclient, "httpClient"));

        Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
        assertEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(true), getFieldValue(syncHttpClient, "delegate"));
        assertNotEquals(HttpClientProvider.httpClient(false), getFieldValue(syncHttpClient, "delegate"));
    }

    @Test
    void should_use_default_http_client_for_watsonx_project_service() throws Exception {

        Stream.of(true, false).forEach(verifySsl -> {

            try {

                HttpClient customClient = HttpClient.newHttpClient();
                ProjectService projectService = ProjectService.builder()
                    .baseUrl("https://api.dataplatform.cloud.ibm.com")
                    .apiKey("apiKey")
                    .verifySsl(verifySsl)
                    .build();

                Object restclient = getFieldValue(projectService, "client");
                assertNotEquals(customClient, getFieldValue(restclient, "httpClient"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(restclient, "httpClient"));

                Object syncHttpClient = getFieldValue(restclient, "syncHttpClient");
                assertNotEquals(customClient, getFieldValue(syncHttpClient, "delegate"));
                assertEquals(HttpClientProvider.httpClient(verifySsl), getFieldValue(syncHttpClient, "delegate"));

            } catch (Exception e) {
                fail(e);
            }
        });
    }
}
