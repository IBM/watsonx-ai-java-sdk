/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.textprocessing.textextraction;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static com.ibm.watsonx.ai.core.Json.toJson;
import static com.ibm.watsonx.ai.textprocessing.textextraction.TextExtractionParameters.Type.HTML;
import static com.ibm.watsonx.ai.textprocessing.textextraction.TextExtractionParameters.Type.JSON;
import static com.ibm.watsonx.ai.textprocessing.textextraction.TextExtractionParameters.Type.MD;
import static com.ibm.watsonx.ai.textprocessing.textextraction.TextExtractionParameters.Type.PAGE_IMAGES;
import static com.ibm.watsonx.ai.textprocessing.textextraction.TextExtractionParameters.Type.PLAIN_TEXT;
import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.net.http.HttpHeaders;
import java.net.http.HttpResponse.BodyHandler;
import java.nio.charset.Charset;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledInNativeImage;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.skyscreamer.jsonassert.JSONAssert;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.ibm.watsonx.ai.AbstractWatsonxTest;
import com.ibm.watsonx.ai.core.Json;
import com.ibm.watsonx.ai.core.auth.Authenticator;
import com.ibm.watsonx.ai.core.exception.WatsonxException;
import com.ibm.watsonx.ai.core.exception.model.WatsonxError;
import com.ibm.watsonx.ai.project.Project;
import com.ibm.watsonx.ai.project.ProjectService;
import com.ibm.watsonx.ai.project.ProjectStorage;
import com.ibm.watsonx.ai.project.ProjectStorageProperties;
import com.ibm.watsonx.ai.textprocessing.AbstractDocumentUploadReplayTest;
import com.ibm.watsonx.ai.textprocessing.ContainerReference;
import com.ibm.watsonx.ai.textprocessing.CosDataConnection;
import com.ibm.watsonx.ai.textprocessing.CosDataLocation;
import com.ibm.watsonx.ai.textprocessing.CosReference;
import com.ibm.watsonx.ai.textprocessing.CosUrl;
import com.ibm.watsonx.ai.textprocessing.DataReference;
import com.ibm.watsonx.ai.textprocessing.DeleteFileRequest;
import com.ibm.watsonx.ai.textprocessing.Error;
import com.ibm.watsonx.ai.textprocessing.ExtendedSemanticConfig.GroundingMode;
import com.ibm.watsonx.ai.textprocessing.ExtendedSemanticConfig.SchemaMergeStrategy;
import com.ibm.watsonx.ai.textprocessing.KvpFields.KvpField;
import com.ibm.watsonx.ai.textprocessing.KvpFields;
import com.ibm.watsonx.ai.textprocessing.KvpPage;
import com.ibm.watsonx.ai.textprocessing.KvpSlice;
import com.ibm.watsonx.ai.textprocessing.Language;
import com.ibm.watsonx.ai.textprocessing.Metadata;
import com.ibm.watsonx.ai.textprocessing.Mode;
import com.ibm.watsonx.ai.textprocessing.OcrMode;
import com.ibm.watsonx.ai.textprocessing.Schema;
import com.ibm.watsonx.ai.textprocessing.UploadRequest;
import com.ibm.watsonx.ai.textprocessing.textextraction.TextExtractionParameters.EmbeddedImageMode;
import com.ibm.watsonx.ai.textprocessing.textextraction.TextExtractionParameters.KvpMode;
import com.ibm.watsonx.ai.textprocessing.textextraction.TextExtractionParameters.Type;
import com.ibm.watsonx.ai.textprocessing.textextraction.TextExtractionResponse.Entity;
import com.ibm.watsonx.ai.textprocessing.textextraction.TextExtractionResponse.ExtractionResult;

@SuppressWarnings("unchecked")
@ExtendWith(MockitoExtension.class)
@DisabledInNativeImage
@Isolated("Resets the shared HTTP client provider while asserting transport cancellation.")
public class TextExtractionTest extends AbstractWatsonxTest {

    private final String BUCKET_NAME = "my-bucket";
    private final String FILE_NAME = "test.pdf";
    private final String PROCESS_EXTRACTION_ID = "my-id";
    private final String TEXT_EXTRACTION_RESPONSE = """
        {
          "metadata": {
              "id": "%s",
              "created_at": "2023-05-02T16:27:51Z",
              "project_id": "<project-id>"
          },
          "entity": {
              "document_reference": {
                "type": "connection_asset",
                "connection": {
                  "id": "<connection-id>"
                },
                "location": {
                  "file_name": "%s",
                  "bucket": "%s"
                }
              },
            "results_reference": {
              "type": "connection_asset",
              "connection": {
                "id": "<connection-id>"
              },
              "location": {
                "file_name": "%s",
                "bucket": "%s"
              }
            },
            "results": {
              "status": "%s",
              "number_pages_processed": 1,
              "running_at": "2023-05-02T16:28:03Z",
              "completed_at": "2023-05-02T16:28:03Z"
            }
          }
        }""";

    private final String TEXT_EXTRACTION_FAIL_RESPONSE = """
        {
              "metadata": {
                "id": "%s",
                "created_at": "2023-05-02T16:27:51Z",
                "project_id": "<project-id>",
                "name": "extract"
              },
              "entity": {
                "document_reference": {
                  "type": "connection_asset",
                  "connection": {
                     "id": "<connection-id>"
                  },
                  "location": {
                    "file_name": "%s"
                  }
                },
                "results_reference": {
                  "type": "connection_asset",
                  "connection": {
                     "id": "<connection-id>"
                  },
                  "location": {
                    "file_name": "%s"
                  }
                },
                "results": {
                    "error": {
                        "code": "file_download_error",
                        "message": "error message"
                    },
                    "number_pages_processed": 0,
                    "status": "failed"
                }
              }
            }""";


    @RegisterExtension
    WireMockExtension cosServer = WireMockExtension.newInstance()
        .options(wireMockConfig().dynamicPort().dynamicHttpsPort().http2PlainDisabled(true))
        .build();

    @RegisterExtension
    WireMockExtension watsonxServer = WireMockExtension.newInstance()
        .options(wireMockConfig().dynamicPort().dynamicHttpsPort())
        .build();

    TextExtractionService textExtractionService;

    @BeforeEach
    void beforeAll() {
        textExtractionService = TextExtractionService.builder()
            .baseUrl("http://localhost:%s".formatted(watsonxServer.getPort()))
            .cosUrl("http://localhost:%s".formatted(cosServer.getPort()))
            .authenticator(mockAuthenticator)
            .projectId("projectid")
            .documentReference(CosReference.of("<connection_id>", BUCKET_NAME))
            .resultReference(CosReference.of("<connection_id>", BUCKET_NAME))
            .logRequests(true)
            .logResponses(true)
            .build();
    }

    @Test
    void should_cancel_file_deletion_transport_before_response_headers() {
        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("token"));

        assertCancelsTransport(() -> TextExtractionRestClient.builder()
            .baseUrl("https://test.com")
            .cosUrl("https://cos.example.com")
            .version(API_VERSION)
            .timeout(Duration.ofSeconds(5))
            .authenticator(mockAuthenticator)
            .build()
            .deleteFileAsync(DeleteFileRequest.of(BUCKET_NAME, FILE_NAME)));
    }

    @Test
    void should_not_send_file_deletion_retry_after_cancellation() {
        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("token"));

        assertCancelsRetry(() -> TextExtractionRestClient.builder()
            .baseUrl("https://test.com")
            .cosUrl("https://cos.example.com")
            .version(API_VERSION)
            .timeout(Duration.ofSeconds(5))
            .authenticator(mockAuthenticator)
            .build()
            .deleteFileAsync(DeleteFileRequest.of(BUCKET_NAME, FILE_NAME)));
    }

    @Test
    void should_build_text_extraction_parameters_and_start_extraction() throws Exception {

        when(mockAuthenticator.token()).thenReturn("token");
        when(mockAuthenticator.scheme()).thenReturn("Bearer");

        var PARAMETERS = """
            "parameters": {
                    "requested_outputs": ["plain_text"],
                    "mode": "standard",
                    "ocr_mode": "enabled",
                    "languages": ["en", "it"],
                    "auto_rotation_correction": true,
                    "create_embedded_images": "enabled_text",
                    "output_dpi": 150,
                    "output_tokens": true,
                    "kvp_mode": "generic_with_semantic",
                    "semantic_config": {
                        "enable_text_hints": true,
                        "enable_schema_kvp": true,
                        "grounding_mode": "fast",
                        "schemas_merge_strategy": "merge",
                        "force_schema_name": "None",
                        "default_model_name": "defaultModelName",
                        "schemas": [
                            {
                                "document_type": "Invoice",
                                "document_description": "Invoice with totals and billing details",
                                "fields": {
                                    "my_field": {
                                            "description": "description",
                                            "example": "example",
                                            "available_options": [ "value" ]
                                    },
                                    "my_field_2": {
                                            "description": "description",
                                            "example": "example"
                                    }
                                },
                                "pages": {
                                    "page_description": "page description",
                                    "slices": [
                                        {
                                            "fields": {
                                                "my_field": {
                                                        "description": "description",
                                                        "example": "example",
                                                        "available_options": [ "value" ]
                                                },
                                                "my_field_2": {
                                                        "description": "description",
                                                        "example": "example"
                                                }
                                            },
                                            "normalized_bbox": [0.0, 0.0, 1.0, 1.0]
                                        }
                                    ]
                                },
                                "additional_prompt_instructions": "additional instructions"
                            }
                        ],
                        "task_model_name_override": {
                            "test": "test"
                        }
                    }
                }""";

        var RESULT = """
            {
                "metadata": {
                    "id": "abc123",
                    "created_at": "2025-06-25T10:15:30Z",
                    "space_id": "3fc54cf1-252f-424b-b52d-5cdd9814987f",
                    "project_id": "3fc54cf1-252f-424b-b52d-5cdd9814987f"
                },
                "entity": {
                    "document_reference": {
                      "type": "connection_asset",
                      "connection": {
                          "id": "conn-456"
                      },
                      "location": {
                          "file_name": "document.pdf",
                          "bucket": "my-bucket"
                      }
                    },
                    "results_reference": {
                        "type": "connection_asset",
                        "connection": {
                            "id": "conn-456"
                        },
                        "location": {
                            "file_name": "/results/",
                            "bucket": "my-results-bucket"
                        }
                    },
                    "results": {
                        "status": "completed",
                        "number_pages_processed": 5,
                        "running_at": "2025-06-25T10:16:00Z",
                        "completed_at": "2025-06-25T10:18:00Z",
                        "total_pages": 5,
                        "location": [
                            "cos://my-results-bucket/results/output1.txt",
                            "cos://my-results-bucket/results/output2.txt"
                        ],
                        "error": {
                            "code": "NONE",
                            "message": "No error",
                            "more_info": "more info"
                        }
                    },
                    %s,
                    "custom": {
                        "name": "model",
                        "size": 2
                    }
                }
            }""".formatted(PARAMETERS);

        Metadata metadata =
            new Metadata("abc123", "2025-06-25T10:15:30Z", null, "3fc54cf1-252f-424b-b52d-5cdd9814987f", "3fc54cf1-252f-424b-b52d-5cdd9814987f");

        DataReference documentReference =
            new DataReference("connection_asset", new CosDataConnection("conn-456"), new CosDataLocation("document.pdf", "my-bucket", null));

        DataReference resultReference =
            new DataReference("connection_asset", new CosDataConnection("conn-456"), new CosDataLocation("/results/", "my-results-bucket", null));

        ExtractionResult extractionResult = new ExtractionResult("completed", 5, "2025-06-25T10:16:00Z", "2025-06-25T10:18:00Z", 5,
            List.of("cos://my-results-bucket/results/output1.txt", "cos://my-results-bucket/results/output2.txt"),
            new Error("NONE", "No error", "more info"));

        KvpFields kvpFields = KvpFields.builder()
            .add("my_field", KvpField.of("description", "example", List.of("value")))
            .add("my_field_2", KvpField.of("description", "example"))
            .build();

        Schema schema = Schema.builder()
            .documentType("Invoice")
            .documentDescription("Invoice with totals and billing details")
            .fields(kvpFields)
            .pages(KvpPage.of(
                "page description",
                KvpSlice.of(kvpFields, List.of(0.0, 0.0, 1.0, 1.0))))
            .additionalPromptInstructions("additional instructions")
            .build();

        TextExtractionSemanticConfig semanticConfig = TextExtractionSemanticConfig.builder()
            .enableTextHints(true)
            .enableSchemaKvp(true)
            .groundingMode(GroundingMode.FAST)
            .schemasMergeStrategy(SchemaMergeStrategy.MERGE)
            .forceSchemaName("None")
            .schemas(List.of(schema))
            .defaultModelName("defaultModelName")
            .taskModelNameOverride(Map.of("test", "test"))
            .build();

        TextExtractionParameters params = TextExtractionParameters.builder()
            .transactionId("my-transaction-id")
            .requestedOutputs(Type.PLAIN_TEXT)
            .mode(Mode.STANDARD)
            .ocrMode(OcrMode.ENABLED)
            .languages(Language.ENGLISH, Language.ITALIAN)
            .autoRotationCorrection(true)
            .createEmbeddedImages(EmbeddedImageMode.ENABLED_TEXT)
            .outputDpi(150)
            .outputTokens(true)
            .kvpMode(KvpMode.GENERIC_WITH_SEMANTIC)
            .semanticConfig(semanticConfig)
            .outputFileName("newfile")
            .removeOutputFile(true)
            .removeUploadedFile(true)
            .documentReference(CosReference.of("connection", "bucket"))
            .resultReference(CosReference.of("connection2", "bucket2"))
            .addCustomProperty("name", "model")
            .addCustomProperty("size", 2)
            .build();

        Parameters parameters = params.toParameters();

        Entity entity = new Entity(documentReference, resultReference, extractionResult, parameters, Map.of("name", "model", "size", 2));
        JSONAssert.assertEquals(RESULT, Json.toJson(new TextExtractionResponse(metadata, entity)), true);

        JSONAssert.assertEquals(Json.toJson(parameters), Json.toJson(params.toParameters()), true);
        assertEquals("newfile", params.outputFileName());
        assertTrue(params.isRemoveOutputFile());
        assertTrue(params.isRemoveUploadedFile());
        assertEquals(CosReference.of("connection", "bucket"), params.documentReference());
        assertEquals(CosReference.of("connection2", "bucket2"), params.resultReference());

        watsonxServer.stubFor(post("/ml/v1/text/extractions?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer token"))
            .withHeader("Content-Type", equalTo("application/json"))
            .withHeader("Accept", equalTo("application/json"))
            .withRequestBody(equalToJson("""
                {
                    "project_id": "projectid",
                    "document_reference": {
                        "type": "connection_asset",
                        "connection": {
                            "id": "connection"
                        },
                        "location": {
                            "file_name": "file.pdf",
                            "bucket": "bucket"
                        }
                    },
                    "results_reference": {
                        "type": "connection_asset",
                        "connection": {
                            "id": "connection2"
                        },
                        "location": {
                            "file_name": "newfile",
                            "bucket": "bucket2"
                        }
                    },
                    %s,
                    "custom": {
                        "name": "model",
                        "size": 2
                    }
                }""".formatted(PARAMETERS)))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody(RESULT)
            ));

        params = TextExtractionParameters.builder()
            .transactionId("my-transaction-id")
            .requestedOutputs(Type.PLAIN_TEXT)
            .mode(Mode.STANDARD)
            .ocrMode(OcrMode.ENABLED)
            .languages(Language.ENGLISH, Language.ITALIAN)
            .autoRotationCorrection(true)
            .createEmbeddedImages(EmbeddedImageMode.ENABLED_TEXT)
            .outputDpi(150)
            .outputTokens(true)
            .kvpMode(KvpMode.GENERIC_WITH_SEMANTIC)
            .semanticConfig(semanticConfig)
            .outputFileName("newfile")
            .documentReference(CosReference.of("connection", "bucket"))
            .resultReference(CosReference.of("connection2", "bucket2"))
            .addCustomProperty("name", "model")
            .addCustomProperty("size", 2)
            .build();

        var result = textExtractionService.startExtraction("file.pdf", params);
        assertEquals(metadata, result.metadata());
        assertEquals(entity, result.entity());
    }

    @Test
    void should_start_extraction() throws Exception {

        var EXPECTED = """
              {
                "metadata": {
                    "id": "34f538a4-22d6-4d55-9bf9-98512ae7c256",
                    "created_at": "2025-06-27T12:08:59.582Z",
                    "project_id": "<project-id>"
                },
                "entity": {
                    "document_reference": {
                        "type": "connection_asset",
                        "connection": {
                            "id": "<connection-id>"
                        },
                        "location": {
                            "file_name": "myfile.pdf",
                            "bucket": "bucket"
                        }
                    },
                    "results_reference": {
                        "type": "connection_asset",
                        "connection": {
                            "id": "<connection-id>"
                        },
                        "location": {
                            "file_name": "myfile.txt",
                            "bucket": "bucket"
                        }
                    },
                    "parameters": {
                        "requested_outputs": [
                            "plain_text"
                        ],
                        "mode": "standard",
                        "languages": [
                            "it"
                        ],
                        "create_embedded_images": "disabled",
                        "output_dpi": 72,
                        "output_tokens": true
                    },
                    "results": {
                        "status": "submitted",
                        "number_pages_processed": 0
                    }
                }
            }""";

        watsonxServer.stubFor(post("/ml/v1/text/extractions?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withHeader("Content-Type", equalTo("application/json"))
            .withHeader("Accept", equalTo("application/json"))
            .withRequestBody(equalToJson("""
                {
                    "project_id": "<project-id>",
                    "document_reference": {
                        "type": "connection_asset",
                        "connection": {
                            "id": "<connection_id>"
                        },
                        "location": {
                            "file_name": "myfile.pdf",
                            "bucket": "bucket"
                        }
                    },
                    "results_reference": {
                        "type": "connection_asset",
                        "connection": {
                            "id": "<connection_id>"
                        },
                        "location": {
                            "file_name": "myfile.txt",
                            "bucket": "bucket"
                        }
                    },
                    "parameters": {
                        "requested_outputs" : [ "plain_text" ]
                    }
                }"""))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody(EXPECTED)
            )
        );

        when(mockAuthenticator.token()).thenReturn("my-super-token");

        var textExtractionService = TextExtractionService.builder()
            .authenticator(mockAuthenticator)
            .projectId("<project-id>")
            .baseUrl(URI.create("http://localhost:%s".formatted(watsonxServer.getPort())))
            .cosUrl(CosUrl.AU_SYD)
            .documentReference(CosReference.of("<connection_id>", "bucket"))
            .resultReference(CosReference.of("<connection_id>", "bucket"))
            .logRequests(true)
            .logResponses(true)
            .build();

        var response = textExtractionService.startExtraction("myfile.pdf");
        JSONAssert.assertEquals(EXPECTED, Json.toJson(response), true);
    }

    @Test
    void should_start_extraction_with_parameters() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        watsonxServer.stubFor(post("/ml/v1/text/extractions?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withHeader("Content-Type", equalTo("application/json"))
            .withHeader("Accept", equalTo("application/json"))
            .withHeader(TRANSACTION_ID_HEADER, equalTo("my-transaction-id"))
            .withRequestBody(equalToJson("""
                {
                    "project_id": "new-project-id",
                    "space_id": "new-space-id",
                    "document_reference": {
                        "type": "connection_asset",
                        "connection": {
                            "id": "my-new-connection"
                        },
                        "location": {
                            "file_name": "myfile.pdf",
                            "bucket": "my-new-bucket"
                        }
                    },
                    "results_reference": {
                        "type": "connection_asset",
                        "connection": {
                            "id": "my-new-connection-2"
                        },
                        "location": {
                            "file_name": "myfile.md",
                            "bucket": "my-new-bucket-2"
                        }
                    },
                    "parameters" : {
                      "requested_outputs" : [ "md" ]
                    },
                    "custom": {
                      "key": "value"
                    }
                }"""))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody("{}")
            ));


        var textExtractionService = TextExtractionService.builder()
            .authenticator(mockAuthenticator)
            .projectId("<project-id>")
            .baseUrl(URI.create("http://localhost:%s".formatted(watsonxServer.getPort())))
            .cosUrl(CosUrl.BR_SAO)
            .documentReference(CosReference.of("<connection_id>", "bucket"))
            .resultReference(CosReference.of("<connection_id>", "bucket"))
            .logRequests(true)
            .logResponses(true)
            .build();

        var parameters = TextExtractionParameters.builder()
            .projectId("new-project-id")
            .spaceId("new-space-id")
            .documentReference(CosReference.of("my-new-connection", "my-new-bucket"))
            .resultReference(CosReference.of("my-new-connection-2", "my-new-bucket-2"))
            .requestedOutputs(Type.MD)
            .addCustomProperty("key", "value")
            .transactionId("my-transaction-id")
            .build();

        var response = textExtractionService.startExtraction("myfile.pdf", parameters);
        assertNotNull(response);
    }

    @Test
    void should_start_extraction_with_page_images_output() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        watsonxServer.stubFor(post("/ml/v1/text/extractions?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withHeader("Content-Type", equalTo("application/json"))
            .withHeader("Accept", equalTo("application/json"))
            .withRequestBody(equalToJson("""
                  {
                      "project_id": "<project-id>",
                      "document_reference": {
                          "type": "connection_asset",
                          "connection": {
                              "id": "<connection_id>"
                          },
                          "location": {
                              "file_name": "0.png",
                              "bucket": "bucket"
                          }
                      },
                      "results_reference": {
                          "type": "connection_asset",
                          "connection": {
                              "id": "<connection_id>"
                          },
                          "location": {
                              "file_name": "/",
                              "bucket": "bucket"
                          }
                      },
                      "parameters": {
                          "requested_outputs": ["page_images"]
                      }
                }"""))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody("{}")
            ));

        var textExtractionService = TextExtractionService.builder()
            .authenticator(mockAuthenticator)
            .projectId("<project-id>")
            .cosUrl(CosUrl.CA_MON)
            .baseUrl(URI.create("http://localhost:%s".formatted(watsonxServer.getPort())))
            .documentReference(CosReference.of("<connection_id>", "bucket"))
            .resultReference(CosReference.of("<connection_id>", "bucket"))
            .logRequests(true)
            .logResponses(true)
            .build();

        var parameters = TextExtractionParameters.builder()
            .requestedOutputs(Type.PAGE_IMAGES)
            .build();

        var response = textExtractionService.startExtraction("0.png", parameters);
        assertNotNull(response);
    }

    @Test
    void should_start_extraction_with_multiple_outputs() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        watsonxServer.stubFor(post("/ml/v1/text/extractions?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withHeader("Content-Type", equalTo("application/json"))
            .withHeader("Accept", equalTo("application/json"))
            .withRequestBody(equalToJson("""
                  {
                      "project_id": "<project-id>",
                      "document_reference": {
                          "type": "connection_asset",
                          "connection": {
                              "id": "<connection_id>"
                          },
                          "location": {
                              "file_name": "0.png",
                              "bucket": "bucket"
                          }
                      },
                      "results_reference": {
                          "type": "connection_asset",
                          "connection": {
                              "id": "<connection_id>"
                          },
                          "location": {
                              "file_name": "/",
                              "bucket": "bucket"
                          }
                      },
                      "parameters": {
                          "requested_outputs": ["md", "assembly"]
                      }
                }"""))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody("{}")
            ));

        var textExtractionService = TextExtractionService.builder()
            .authenticator(mockAuthenticator)
            .projectId("<project-id>")
            .baseUrl(URI.create("http://localhost:%s".formatted(watsonxServer.getPort())))
            .cosUrl(CosUrl.CA_TOR)
            .documentReference(CosReference.of("<connection_id>", "bucket"))
            .resultReference(CosReference.of("<connection_id>", "bucket"))
            .logRequests(true)
            .logResponses(true)
            .build();

        var parameters = TextExtractionParameters.builder()
            .requestedOutputs(Type.MD, Type.JSON)
            .build();

        var response = textExtractionService.startExtraction("0.png", parameters);
        assertNotNull(response);
    }

    @Test
    void should_fetch_extraction_request() {

        var RESULT =
            """
                  {
                      "entity": {
                          "document_reference": {
                              "connection": {
                                  "id": "<connection_id>"
                              },
                              "location": {
                                  "bucket": "bucket",
                                  "file_name": "0.png"
                              },
                              "type": "connection_asset"
                          },
                          "parameters": {
                              "create_embedded_images": "disabled",
                              "languages": [
                                  "latn"
                              ],
                              "mode": "standard",
                              "output_dpi": 72,
                              "output_tokens": true,
                              "requested_outputs": [
                                  "md",
                                  "assembly"
                              ]
                          },
                          "results": {
                              "completed_at": "2025-06-27T14:02:32.606Z",
                              "location": [
                                  "test/assembly.json",
                                  "test/assembly.md"
                              ],
                              "number_pages_processed": 1,
                              "running_at": "2025-06-27T14:02:26.902Z",
                              "status": "completed"
                          },
                          "results_reference": {
                              "connection": {
                                  "id": "<connection_id>"
                              },
                              "location": {
                                  "bucket": "bucket",
                                  "file_name": "test/"
                              },
                              "type": "connection_asset"
                          }
                      },
                      "metadata": {
                          "created_at": "2025-06-27T14:02:25.402Z",
                          "id": "b3b85a66-7324-470c-b62e-75579eecf045",
                          "modified_at": "2025-06-27T14:02:32.633Z",
                          "project_id": "<project_id>"
                      }
                }""";

        when(mockAuthenticator.token()).thenReturn("my-super-token");

        watsonxServer.stubFor(get("/ml/v1/text/extractions/b3b85a66-7324-470c-b62e-75579eecf045?version=%s&project_id=%s"
            .formatted(API_VERSION, URLEncoder.encode("<project_id>", Charset.defaultCharset())))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withHeader("Accept", equalTo("application/json"))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody(RESULT)
            ));

        var textExtractionService = TextExtractionService.builder()
            .authenticator(mockAuthenticator)
            .projectId("<project_id>")
            .baseUrl(URI.create("http://localhost:%s".formatted(watsonxServer.getPort())))
            .cosUrl(CosUrl.EU_DE)
            .documentReference(CosReference.of("<connection_id>", "bucket"))
            .resultReference(CosReference.of("<connection_id>", "bucket"))
            .logRequests(true)
            .logResponses(true)
            .build();

        var response = textExtractionService.fetchExtractionRequest("b3b85a66-7324-470c-b62e-75579eecf045");
        JSONAssert.assertEquals(RESULT, Json.toJson(response), true);

        var projectId = URLEncoder.encode("new-project-id", Charset.defaultCharset());
        var spaceId = URLEncoder.encode("new-space-id", Charset.defaultCharset());

        watsonxServer
            .stubFor(get("/ml/v1/text/extractions/b3b85a66-7324-470c-b62e-75579eecf045?version=%s&project_id=%s".formatted(API_VERSION, projectId))
                .withHeader("Authorization", equalTo("Bearer my-super-token"))
                .withHeader("Accept", equalTo("application/json"))
                .withHeader(TRANSACTION_ID_HEADER, equalTo("my-transaction-id"))
                .willReturn(aResponse()
                    .withStatus(200)
                    .withBody("{}")
                ));

        var parameters = TextExtractionFetchParameters.builder()
            .projectId("new-project-id")
            .transactionId("my-transaction-id")
            .build();

        response = textExtractionService.fetchExtractionRequest("b3b85a66-7324-470c-b62e-75579eecf045", parameters);
        assertNotNull(response);

        textExtractionService = TextExtractionService.builder()
            .authenticator(mockAuthenticator)
            .spaceId("<space_id>")
            .baseUrl(URI.create("http://localhost:%s".formatted(watsonxServer.getPort())))
            .cosUrl(CosUrl.JP_OSA)
            .documentReference(CosReference.of("<connection_id>", "bucket"))
            .resultReference(CosReference.of("<connection_id>", "bucket"))
            .logRequests(true)
            .logResponses(true)
            .build();

        watsonxServer
            .stubFor(get("/ml/v1/text/extractions/b3b85a66-7324-470c-b62e-75579eecf045?version=%s&space_id=%s".formatted(API_VERSION, spaceId))
                .withHeader("Authorization", equalTo("Bearer my-super-token"))
                .withHeader("Accept", equalTo("application/json"))
                .willReturn(aResponse()
                    .withStatus(200)
                    .withBody("{}")
                ));

        parameters = TextExtractionFetchParameters.builder()
            .spaceId("new-space-id")
            .build();

        response = textExtractionService.fetchExtractionRequest("b3b85a66-7324-470c-b62e-75579eecf045", parameters);
        assertNotNull(response);
    }

    @Test
    void should_delete_extraction_request() {

        var projectId = URLEncoder.encode("<project_id>", Charset.defaultCharset());
        when(mockAuthenticator.token()).thenReturn("my-super-token");

        watsonxServer
            .stubFor(delete("/ml/v1/text/extractions/b3b85a66-7324-470c-b62e-75579eecf045?version=%s&project_id=%s".formatted(API_VERSION, projectId))
                .withHeader("Authorization", equalTo("Bearer my-super-token"))
                .willReturn(aResponse()
                    .withStatus(204)
                ));

        var textExtractionService = TextExtractionService.builder()
            .authenticator(mockAuthenticator)
            .projectId("<project_id>")
            .baseUrl(URI.create("http://localhost:%s".formatted(watsonxServer.getPort())))
            .cosUrl(CosUrl.EU_ES)
            .documentReference(CosReference.of("<connection_id>", "bucket"))
            .resultReference(CosReference.of("<connection_id>", "bucket"))
            .logRequests(true)
            .logResponses(true)
            .build();

        assertTrue(textExtractionService.deleteRequest("b3b85a66-7324-470c-b62e-75579eecf045"));

        watsonxServer
            .stubFor(delete("/ml/v1/text/extractions/b3b85a66-7324-470c-b62e-75579eecf045?version=%s&project_id=%s".formatted(API_VERSION, projectId))
                .withHeader("Authorization", equalTo("Bearer my-super-token"))
                .willReturn(aResponse()
                    .withStatus(404)
                    .withBody("""
                        {
                            "trace": "db2821f494a629c614616e458c85de36",
                            "errors": [
                                {
                                    "code": "text_extraction_event_does_not_exist",
                                    "message": "Text extraction request does not exist."
                                }
                            ]
                        }""")
                ));

        assertFalse(textExtractionService.deleteRequest("b3b85a66-7324-470c-b62e-75579eecf045"));

        projectId = URLEncoder.encode("new-project-id", Charset.defaultCharset());
        var spaceId = URLEncoder.encode("new-space-id", Charset.defaultCharset());

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        watsonxServer
            .stubFor(
                delete("/ml/v1/text/extractions/b3b85a66-7324-470c-b62e-75579eecf045?version=%s&project_id=%s".formatted(API_VERSION, projectId)
                    + "&hard_delete=true")
                    .withHeader("Authorization", equalTo("Bearer my-super-token"))
                    .withHeader(TRANSACTION_ID_HEADER, equalTo("my-transaction-id"))
                    .willReturn(aResponse()
                        .withStatus(204)
                    ));

        var parameters = TextExtractionDeleteParameters.builder()
            .projectId("new-project-id")
            .hardDelete(true)
            .transactionId("my-transaction-id")
            .build();

        assertTrue(textExtractionService.deleteRequest("b3b85a66-7324-470c-b62e-75579eecf045", parameters));

        textExtractionService = TextExtractionService.builder()
            .authenticator(mockAuthenticator)
            .spaceId("<space_id>")
            .baseUrl(URI.create("http://localhost:%s".formatted(watsonxServer.getPort())))
            .cosUrl(CosUrl.JP_TOK)
            .documentReference(CosReference.of("<connection_id>", "bucket"))
            .resultReference(CosReference.of("<connection_id>", "bucket"))
            .logRequests(true)
            .logResponses(true)
            .build();

        watsonxServer
            .stubFor(delete("/ml/v1/text/extractions/b3b85a66-7324-470c-b62e-75579eecf045?version=%s&space_id=%s".formatted(API_VERSION, spaceId))
                .withHeader("Authorization", equalTo("Bearer my-super-token"))
                .willReturn(aResponse()
                    .withStatus(204)
                ));

        parameters = TextExtractionDeleteParameters.builder()
            .spaceId("new-space-id")
            .build();

        assertTrue(textExtractionService.deleteRequest("b3b85a66-7324-470c-b62e-75579eecf045", parameters));
    }

    @Test
    void should_throw_exception_when_http_request_fails() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        when(mockSecureHttpClient.send(any(), any(BodyHandler.class)))
            .thenThrow(IOException.class);

        withWatsonxServiceMock(() -> {
            var textExtractionService = TextExtractionService.builder()
                .authenticator(mockAuthenticator)
                .projectId("<project_id>")
                .baseUrl(URI.create("http://localhost"))
                .cosUrl(CosUrl.EU_GB)
                .logRequests(true)
                .logResponses(true)
                .documentReference(CosReference.of("<connection_id>", "bucket"))
                .resultReference(CosReference.of("<connection_id>", "bucket"))
                .logRequests(true)
                .logResponses(true)
                .build();

            assertThrows(RuntimeException.class, () -> textExtractionService.startExtraction("file.txt"));
            assertThrows(RuntimeException.class, () -> textExtractionService.fetchExtractionRequest("id"));
            assertThrows(RuntimeException.class, () -> textExtractionService.deleteRequest("id"));
            assertThrows(RuntimeException.class, () -> textExtractionService.readFile("test", "id"));
            assertThrows(RuntimeException.class, () -> textExtractionService.deleteFile("test", "id"));

            var error = new WatsonxError(
                400, "error", List.of(new WatsonxError.Error("X", "X", "X")));

            var json = Json.toJson(error);

            when(mockHttpResponse.statusCode()).thenReturn(400);
            when(mockHttpResponse.body()).thenReturn(json);
            when(mockHttpResponse.headers()).thenReturn(HttpHeaders.of(Map.of("Content-Type", List.of("application/json")), (t, u) -> true));

            mockHttpClientSend(any(), any(BodyHandler.class));

            var ex = assertThrows(WatsonxException.class, () -> textExtractionService.deleteRequest("id"));
            JSONAssert.assertEquals(json, ex.getMessage(), true);
        });
    }

    @Test
    void should_add_correct_extension_based_on_output_type() {
        assertEquals("folder.v1/file.md", TextExtractionUtils.addExtension("folder.v1/file", Type.MD));
        assertEquals("folder.v1/file.md", TextExtractionUtils.addExtension("folder.v1/file.pdf", Type.MD));
        assertEquals("folder/.hidden.md", TextExtractionUtils.addExtension("folder/.hidden", Type.MD));
        assertEquals("file.json", TextExtractionUtils.addExtension("file.json", Type.JSON));
        assertEquals("file.html", TextExtractionUtils.addExtension("file.json", Type.HTML));
        assertEquals("/", TextExtractionUtils.addExtension("/", Type.PAGE_IMAGES));
    }

    @Test
    void should_read_file() {

        when(mockAuthenticator.token()).thenReturn("my-super-token");

        cosServer.stubFor(get("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(
                aResponse().withStatus(200)
                    .withBody("test")
            ));

        assertEquals("test", assertDoesNotThrow(() -> textExtractionService.readFile(BUCKET_NAME, FILE_NAME)));
    }

    @ParameterizedTest
    @MethodSource("incompleteCosJsonErrors")
    void should_preserve_incomplete_cos_json_error_on_read(String contentType, String body) {
        when(mockAuthenticator.token()).thenReturn("my-super-token");
        var path = "/%s/%s".formatted(BUCKET_NAME, FILE_NAME);
        cosServer.stubFor(get(path).willReturn(aResponse()
            .withStatus(404).withHeader("Content-Type", contentType).withBody(body)));

        var error = assertThrows(WatsonxException.class, () -> textExtractionService.readFile(BUCKET_NAME, FILE_NAME));

        assertEquals(404, error.statusCode());
        assertEquals(body, error.getMessage());
        cosServer.verify(1, getRequestedFor(urlEqualTo(path)));
    }

    @ParameterizedTest
    @MethodSource("incompleteCosJsonErrors")
    void should_preserve_incomplete_cos_json_error_on_delete(String contentType, String body) {
        when(mockAuthenticator.token()).thenReturn("my-super-token");
        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));
        var path = "/%s/%s".formatted(BUCKET_NAME, FILE_NAME);
        cosServer.stubFor(delete(path).willReturn(aResponse()
            .withStatus(404).withHeader("Content-Type", contentType).withBody(body)));
        var client = TextExtractionRestClient.builder()
            .baseUrl("http://localhost:%s".formatted(watsonxServer.getPort()))
            .cosUrl("http://localhost:%s".formatted(cosServer.getPort()))
            .version(API_VERSION).timeout(Duration.ofSeconds(10)).authenticator(mockAuthenticator).build();

        var error = assertThrows(WatsonxException.class, () -> client.deleteFile(DeleteFileRequest.of(BUCKET_NAME, FILE_NAME)));

        assertEquals(404, error.statusCode());
        assertEquals(body, error.getMessage());
        cosServer.verify(1, deleteRequestedFor(urlEqualTo(path)));
    }

    @ParameterizedTest
    @ValueSource(strings = { "<Message>The specified key does not exist.</Message>", "" })
    void should_map_cos_file_not_found_without_optional_xml_fields(String message) {
        when(mockAuthenticator.token()).thenReturn("my-super-token");
        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));
        var body = "<Error><Code>NoSuchKey</Code>" + message + "</Error>";
        var path = "/%s/%s".formatted(BUCKET_NAME, FILE_NAME);
        cosServer.stubFor(get(path).willReturn(aResponse()
            .withStatus(404).withHeader("Content-Type", "application/xml").withBody(body)));
        cosServer.stubFor(delete(path).willReturn(aResponse()
            .withStatus(404).withHeader("Content-Type", "application/xml").withBody(body)));

        var readError = assertThrows(FileNotFoundException.class, () -> textExtractionService.readFile(BUCKET_NAME, FILE_NAME));
        var deleteError = assertThrows(FileNotFoundException.class, () -> textExtractionService.deleteFile(BUCKET_NAME, FILE_NAME));

        var expectedMessage = message.isEmpty() ? body : "The specified key does not exist.";
        assertEquals(expectedMessage, readError.getMessage());
        assertEquals(expectedMessage, deleteError.getMessage());
    }

    @Test
    void should_preserve_cos_bucket_not_found_error_on_read() {
        when(mockAuthenticator.token()).thenReturn("my-super-token");
        var body = "<Error><Code>NoSuchBucket</Code><Message>The specified bucket does not exist.</Message></Error>";
        cosServer.stubFor(get("/%s/%s".formatted(BUCKET_NAME, FILE_NAME)).willReturn(aResponse()
            .withStatus(404).withHeader("Content-Type", "application/xml").withBody(body)));

        var error = assertThrows(WatsonxException.class, () -> textExtractionService.readFile(BUCKET_NAME, FILE_NAME));

        assertEquals(404, error.statusCode());
        assertEquals(body, error.getMessage());
        assertEquals("NoSuchBucket", error.details().orElseThrow().errors().get(0).code());
    }

    @Test
    void should_extract_and_fetch_text_from_existing_file() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");

        var outputFileName = FILE_NAME.replace(".pdf", ".txt");
        mockServers(outputFileName, false, false);

        String textExtracted = textExtractionService.extractAndFetch(FILE_NAME);
        assertEquals("Hello", textExtracted);

        watsonxServer.verify(1, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        watsonxServer.verify(1, getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
        cosServer.verify(0, putRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(1, getRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
    }

    @Test
    void should_upload_extract_and_fetch_using_input_stream() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");

        var inputStream = TextExtractionTest.class.getClassLoader().getResourceAsStream(FILE_NAME);
        var outputFileName = FILE_NAME.replace(".pdf", ".txt");

        mockServers(outputFileName, false, false);

        String textExtracted = textExtractionService.uploadExtractAndFetch(inputStream, FILE_NAME);
        assertEquals("Hello", textExtracted);

        watsonxServer.verify(1, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        watsonxServer.verify(1, getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
        cosServer.verify(1, putRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(1, getRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
    }

    @Test
    void should_upload_extract_and_fetch_using_file() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");

        var file = new File(TextExtractionTest.class.getClassLoader().getResource(FILE_NAME).toURI());
        var outputFileName = file.getName().replace(".pdf", ".txt");

        mockServers(outputFileName, false, false);

        String textExtracted = textExtractionService.uploadExtractAndFetch(file);
        assertEquals("Hello", textExtracted);

        watsonxServer.verify(1, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        watsonxServer.verify(1, getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
        cosServer.verify(1, putRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(1, getRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
    }

    @Test
    void should_throw_exception_when_uploading_non_existent_file() throws Exception {

        var file = new File("doesnotexist.pdf");
        var outputFileName = file.getName().replace(".pdf", ".txt");

        mockServers(outputFileName, false, false);

        FileNotFoundException ex = assertThrows(FileNotFoundException.class,
            () -> textExtractionService.uploadExtractAndFetch(file));
        assertNotNull(ex.getMessage());
        assertTrue(ex.getMessage().startsWith("doesnotexist.pdf"));

        watsonxServer.verify(0, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        watsonxServer.verify(0, getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
        cosServer.verify(0, putRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, getRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
    }

    @Test
    void should_start_extraction_for_existing_file() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");

        var outputFileName = FILE_NAME.replace(".pdf", ".txt");
        mockServers(outputFileName, false, false);

        var result = textExtractionService.startExtraction(FILE_NAME);
        assertEquals(PROCESS_EXTRACTION_ID, result.metadata().id());

        watsonxServer.verify(1, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        watsonxServer.verify(0, getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
        cosServer.verify(0, putRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, getRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
    }

    @Test
    void should_upload_and_start_extraction_using_file() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");

        var file = new File(TextExtractionTest.class.getClassLoader().getResource(FILE_NAME).toURI());
        var outputFileName = file.getName().replace(".pdf", ".txt");

        mockServers(outputFileName, false, false);

        var result = textExtractionService.uploadAndStartExtraction(file);
        assertEquals(PROCESS_EXTRACTION_ID, result.metadata().id());

        watsonxServer.verify(1, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        watsonxServer.verify(0, getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
        cosServer.verify(1, putRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, getRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
    }

    @Test
    void should_throw_exception_when_uploading_and_starting_with_non_existent_file() throws Exception {

        var file = new File("doesnotexist.pdf");
        var outputFileName = file.getName().replace(".pdf", ".txt");

        mockServers(outputFileName, false, false);

        TextExtractionException ex = assertThrows(TextExtractionException.class,
            () -> textExtractionService.uploadAndStartExtraction(file));
        assertEquals(ex.code(), "file_not_found");
        assertTrue(ex.getCause() instanceof FileNotFoundException);

        watsonxServer.verify(0, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        watsonxServer.verify(0, getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
        cosServer.verify(0, putRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, getRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
    }

    @Test
    void should_upload_and_start_extraction_using_input_stream() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");

        InputStream inputStream = TextExtractionTest.class.getClassLoader().getResourceAsStream(FILE_NAME);
        String outputFileName = FILE_NAME.replace(".pdf", ".txt");

        mockServers(outputFileName, false, false);

        var result = textExtractionService.uploadAndStartExtraction(inputStream, FILE_NAME);
        assertEquals(PROCESS_EXTRACTION_ID, result.metadata().id());

        watsonxServer.verify(1, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        watsonxServer.verify(0, getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
        cosServer.verify(1, putRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, getRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
    }

    @Test
    void should_remove_uploaded_and_output_files_after_extraction() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        when(mockAuthenticator.tokenAsync()).thenReturn(CompletableFuture.completedFuture("my-super-token"));

        var outputFileName = "myNewOutput.json";
        var file = new File(TextExtractionTest.class.getClassLoader().getResource(FILE_NAME).toURI());

        mockServers(outputFileName, true, true);

        TextExtractionParameters parameters = TextExtractionParameters.builder()
            .removeOutputFile(true)
            .removeUploadedFile(true)
            .build();

        var asyncEx1 = assertThrows(
            IllegalArgumentException.class,
            () -> textExtractionService.startExtraction(FILE_NAME, parameters));
        assertTrue(asyncEx1.getMessage().contains("parameters"));

        var asyncEx2 = assertThrows(
            IllegalArgumentException.class,
            () -> textExtractionService.uploadAndStartExtraction(file, parameters));
        assertTrue(asyncEx2.getMessage().contains("parameters"));

        watsonxServer.verify(0, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        watsonxServer.verify(0, getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
        cosServer.verify(0, putRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, getRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));

        String extractedText = textExtractionService.uploadExtractAndFetch(file, parameters);
        assertEquals("Hello", extractedText);
        waitForRequests(cosServer, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))), 1);
        waitForRequests(cosServer, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))), 1);
        watsonxServer.verify(1, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        watsonxServer.verify(1, getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
        cosServer.verify(1, putRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(1, getRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
        cosServer.verify(1, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(1, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
    }

    @Test
    void should_delete_preexisting_document_when_extract_and_fetch_with_remove_uploaded_file() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        when(mockAuthenticator.tokenAsync()).thenReturn(CompletableFuture.completedFuture("my-super-token"));

        var outputFileName = "myNewOutput.json";
        mockServers(outputFileName, true, true);

        // extractAndFetch(String,...) with removeUploadedFile=true deletes the pre-existing
        // document at absolutePath even though no file was uploaded by this call.
        TextExtractionParameters parameters = TextExtractionParameters.builder()
            .removeOutputFile(true)
            .removeUploadedFile(true)
            .build();

        String extractedText = textExtractionService.extractAndFetch(FILE_NAME, parameters);
        assertEquals("Hello", extractedText);
        waitForRequests(cosServer, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))), 1);
        waitForRequests(cosServer, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))), 1);
        watsonxServer.verify(1, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        watsonxServer.verify(1, getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
        cosServer.verify(0, putRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(1, getRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
        cosServer.verify(1, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(1, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
    }

    @Test
    void should_use_correct_buckets_for_read_and_delete_when_buckets_differ() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        when(mockAuthenticator.tokenAsync()).thenReturn(CompletableFuture.completedFuture("my-super-token"));

        var documentBucket = "documents-bucket";
        var resultsBucket = "results-bucket";
        var outputFileName = "output.txt";

        watsonxServer.stubFor(post("/ml/v1/text/extractions?version=%s".formatted(API_VERSION))
            .willReturn(aResponse().withStatus(200).withBody(TEXT_EXTRACTION_RESPONSE
                .formatted(PROCESS_EXTRACTION_ID, FILE_NAME, documentBucket, outputFileName, resultsBucket, "submitted"))));

        watsonxServer.stubFor(get("/ml/v1/text/extractions/%s?version=%s&project_id=%s".formatted(PROCESS_EXTRACTION_ID, API_VERSION, "projectid"))
            .willReturn(aResponse().withStatus(200).withBody(TEXT_EXTRACTION_RESPONSE
                .formatted(PROCESS_EXTRACTION_ID, FILE_NAME, documentBucket, outputFileName, resultsBucket, "completed"))));

        // The extracted output lives in the RESULTS bucket: a read from the document bucket would 404.
        cosServer.stubFor(get("/%s/%s".formatted(resultsBucket, outputFileName))
            .willReturn(aResponse().withStatus(200).withBody("Hello")));
        // The uploaded file lives in the DOCUMENT bucket; the output file in the RESULTS bucket.
        cosServer.stubFor(delete("/%s/%s".formatted(documentBucket, FILE_NAME)).willReturn(aResponse().withStatus(200)));
        cosServer.stubFor(delete("/%s/%s".formatted(resultsBucket, outputFileName)).willReturn(aResponse().withStatus(200)));

        var parameters = TextExtractionParameters.builder()
            .removeUploadedFile(true)
            .removeOutputFile(true)
            .documentReference(CosReference.of("conn-doc", documentBucket))
            .resultReference(CosReference.of("conn-res", resultsBucket))
            .build();

        assertEquals("Hello", textExtractionService.extractAndFetch(FILE_NAME, parameters));

        waitForRequests(cosServer, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(documentBucket, FILE_NAME))), 1);
        waitForRequests(cosServer, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(resultsBucket, outputFileName))), 1);

        // Read targets the results bucket (not the document bucket).
        cosServer.verify(1, getRequestedFor(urlEqualTo("/%s/%s".formatted(resultsBucket, outputFileName))));
        cosServer.verify(0, getRequestedFor(urlEqualTo("/%s/%s".formatted(documentBucket, outputFileName))));
        // Uploaded-file delete targets the document bucket; output-file delete targets the results bucket.
        cosServer.verify(1, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(documentBucket, FILE_NAME))));
        cosServer.verify(1, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(resultsBucket, outputFileName))));
    }

    @Test
    void should_use_md_extension_when_output_type_is_md() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");

        var outputFileName = "test.md";
        mockServers(outputFileName, false, false);

        textExtractionService.startExtraction("test", TextExtractionParameters.builder().requestedOutputs(MD).build());
        watsonxServer.verify(1, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        watsonxServer.verify(0, getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
        cosServer.verify(0, putRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, getRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
    }

    @ParameterizedTest
    @EnumSource(value = Type.class, names = { "JSON", "TABLES_JSON" })
    void should_use_json_extension_when_output_type_is_json(Type type) throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        var outputFileName = "test.json";

        mockServers(outputFileName, false, false);

        textExtractionService.startExtraction(FILE_NAME, TextExtractionParameters.builder().requestedOutputs(type).outputTokensAndBbox(true).build());
        watsonxServer.verify(1, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions"))
            .withRequestBody(matchingJsonPath("$.parameters.requested_outputs[0]", equalTo(type.value())))
            .withRequestBody(matchingJsonPath("$.parameters.output_tokens_and_bbox", equalTo("true"))));
        watsonxServer.verify(0, getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
        cosServer.verify(0, putRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, getRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
    }

    @Test
    void should_use_txt_extension_when_output_type_is_plain_text() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        var outputFileName = "test.txt";

        mockServers(outputFileName, false, false);

        textExtractionService.startExtraction(FILE_NAME, TextExtractionParameters.builder().requestedOutputs(PLAIN_TEXT).build());
        watsonxServer.verify(1, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        watsonxServer.verify(0, getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
        cosServer.verify(0, putRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, getRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
    }

    @Test
    void should_use_folder_when_output_type_is_page_images() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        var outputFolderName = "/";

        mockServers(outputFolderName, false, false);

        textExtractionService.startExtraction(FILE_NAME, TextExtractionParameters.builder().requestedOutputs(PAGE_IMAGES).build());
        watsonxServer.verify(1, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        watsonxServer.verify(0, getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
        cosServer.verify(0, putRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, getRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFolderName))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFolderName))));
    }

    @Test
    void should_use_folder_when_multiple_output_types_are_requested() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        var outputFolderName = "/";

        mockServers(outputFolderName, false, false);

        textExtractionService.startExtraction(FILE_NAME,
            TextExtractionParameters.builder().requestedOutputs(MD, JSON, PLAIN_TEXT, PAGE_IMAGES, HTML).build());
        watsonxServer.verify(1, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        watsonxServer.verify(0, getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
        cosServer.verify(0, putRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, getRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFolderName))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFolderName))));
    }

    @Test
    void should_start_extraction_with_custom_output_folder() throws Exception {

        var outputFolderName = "myFolder/";
        when(mockAuthenticator.token()).thenReturn("my-super-token");

        var outputFileName = outputFolderName + FILE_NAME.replace(".pdf", ".txt");
        mockServers(outputFileName, false, false);

        var parameters = TextExtractionParameters.builder().outputFileName(outputFolderName).build();
        var result = textExtractionService.startExtraction(FILE_NAME, parameters);
        assertEquals(PROCESS_EXTRACTION_ID, result.metadata().id());

        watsonxServer.verify(1, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        watsonxServer.verify(0, getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
        cosServer.verify(0, putRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, getRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
    }

    @Test
    void should_start_extraction_with_custom_folder_and_multiple_outputs() throws Exception {

        var outputFolderName = "myFolder/";
        when(mockAuthenticator.token()).thenReturn("my-super-token");

        mockServers(outputFolderName, false, false);

        var parameters = TextExtractionParameters.builder()
            .requestedOutputs(Type.MD, Type.PLAIN_TEXT)
            .outputFileName(outputFolderName)
            .build();

        var result = textExtractionService.startExtraction(FILE_NAME, parameters);
        assertEquals(PROCESS_EXTRACTION_ID, result.metadata().id());

        watsonxServer.verify(1, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        watsonxServer.verify(0, getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
        cosServer.verify(0, putRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, getRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFolderName))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFolderName))));
    }

    @Test
    void should_throw_exception_when_fetching_multiple_output_files() throws URISyntaxException {

        var outputFolderName = "myFolder/";

        mockServers(outputFolderName, false, false);
        var ex = assertThrows(TextExtractionException.class, () -> {
            textExtractionService.extractAndFetch(
                FILE_NAME,
                TextExtractionParameters.builder()
                    .outputFileName("myFolder/")
                    .requestedOutputs(MD, JSON, PLAIN_TEXT, PAGE_IMAGES, HTML)
                    .mode(Mode.STANDARD)
                    .ocrMode(OcrMode.DISABLED)
                    .autoRotationCorrection(false)
                    .createEmbeddedImages(EmbeddedImageMode.DISABLED)
                    .outputDpi(16)
                    .outputTokens(false)
                    .build());
        });

        assertEquals("fetch_operation_not_allowed", ex.code());
        assertEquals("The fetch operation cannot be executed if more than one file is to be generated", ex.getMessage());

        File file = new File(TextExtractionTest.class.getClassLoader().getResource(FILE_NAME).toURI());

        ex = assertThrows(TextExtractionException.class, () -> {
            textExtractionService.uploadExtractAndFetch(
                file,
                TextExtractionParameters.builder()
                    .outputFileName("myFolder/")
                    .requestedOutputs(MD, JSON, PLAIN_TEXT, PAGE_IMAGES, HTML)
                    .mode(Mode.STANDARD)
                    .ocrMode(OcrMode.DISABLED)
                    .autoRotationCorrection(false)
                    .createEmbeddedImages(EmbeddedImageMode.DISABLED)
                    .outputDpi(16)
                    .outputTokens(false)
                    .build());
        });

        assertEquals("fetch_operation_not_allowed", ex.code());
        assertEquals("The fetch operation cannot be executed if more than one file is to be generated",
            ex.getMessage());

        InputStream inputStream = TextExtractionTest.class.getClassLoader().getResourceAsStream(FILE_NAME);

        ex = assertThrows(TextExtractionException.class, () -> {
            textExtractionService.uploadExtractAndFetch(
                inputStream,
                FILE_NAME,
                TextExtractionParameters.builder()
                    .outputFileName("myFolder/")
                    .requestedOutputs(MD, JSON, PLAIN_TEXT, PAGE_IMAGES, HTML)
                    .mode(Mode.STANDARD)
                    .ocrMode(OcrMode.DISABLED)
                    .autoRotationCorrection(false)
                    .createEmbeddedImages(EmbeddedImageMode.DISABLED)
                    .outputDpi(16)
                    .outputTokens(false)
                    .build());
        });
        assertEquals("fetch_operation_not_allowed", ex.code());
        assertEquals("The fetch operation cannot be executed if more than one file is to be generated",
            ex.getMessage());
    }

    @Test
    void should_throw_exception_when_fetching_page_images_output() throws URISyntaxException {

        var outputFolderName = "myFolder/";
        var inputStream = TextExtractionTest.class.getClassLoader().getResourceAsStream(FILE_NAME);
        var file = new File(TextExtractionTest.class.getClassLoader().getResource(FILE_NAME).toURI());

        mockServers(outputFolderName, false, false);
        var ex = assertThrows(TextExtractionException.class, () -> {
            textExtractionService.extractAndFetch(
                FILE_NAME,
                TextExtractionParameters.builder()
                    .outputFileName("myFolder/")
                    .requestedOutputs(PAGE_IMAGES)
                    .build());
        });
        assertEquals("fetch_operation_not_allowed", ex.code());
        assertEquals("The fetch operation cannot be executed for the type \"page_images\"",
            ex.getMessage());

        ex = assertThrows(TextExtractionException.class, () -> {
            textExtractionService.uploadExtractAndFetch(
                file,
                TextExtractionParameters.builder()
                    .outputFileName("myFolder/")
                    .requestedOutputs(PAGE_IMAGES)
                    .build());
        });
        assertEquals("fetch_operation_not_allowed", ex.code());
        assertEquals("The fetch operation cannot be executed for the type \"page_images\"",
            ex.getMessage());

        ex = assertThrows(TextExtractionException.class, () -> {
            textExtractionService.uploadExtractAndFetch(
                inputStream,
                FILE_NAME,
                TextExtractionParameters.builder()
                    .outputFileName("myFolder/")
                    .requestedOutputs(PAGE_IMAGES)
                    .build());
        });
        assertEquals("fetch_operation_not_allowed", ex.code());
        assertEquals("The fetch operation cannot be executed for the type \"page_images\"",
            ex.getMessage());
    }


    @Test
    void should_handle_long_running_extraction_with_retries() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        var outputFileName = FILE_NAME.replace(".pdf", ".txt");

        watsonxServer.stubFor(post("/ml/v1/text/extractions?version=%s".formatted(API_VERSION))
            .inScenario("long_response")
            .whenScenarioStateIs(Scenario.STARTED)
            .willSetStateTo("firstIteration")
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withHeader("Content-Type", equalTo("application/json"))
            .withHeader("Accept", equalTo("application/json"))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody(TEXT_EXTRACTION_RESPONSE.formatted(PROCESS_EXTRACTION_ID, FILE_NAME, BUCKET_NAME, outputFileName, BUCKET_NAME,
                    "submitted"))
            ));

        watsonxServer.stubFor(get("/ml/v1/text/extractions/%s?version=%s&project_id=%s".formatted(PROCESS_EXTRACTION_ID, API_VERSION, "projectid"))
            .inScenario("long_response")
            .whenScenarioStateIs("firstIteration")
            .willSetStateTo("secondIteration")
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withHeader("Accept", equalTo("application/json"))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody(TEXT_EXTRACTION_RESPONSE.formatted(PROCESS_EXTRACTION_ID, FILE_NAME, BUCKET_NAME, outputFileName, BUCKET_NAME,
                    "running"))
            ));

        watsonxServer.stubFor(get("/ml/v1/text/extractions/%s?version=%s&project_id=%s".formatted(PROCESS_EXTRACTION_ID, API_VERSION, "projectid"))
            .inScenario("long_response")
            .whenScenarioStateIs("secondIteration")
            .willSetStateTo(Scenario.STARTED)
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withHeader("Accept", equalTo("application/json"))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody(TEXT_EXTRACTION_RESPONSE.formatted(PROCESS_EXTRACTION_ID, FILE_NAME, BUCKET_NAME, outputFileName, BUCKET_NAME,
                    "completed"))
            ));

        cosServer.stubFor(get("/%s/%s".formatted(BUCKET_NAME, outputFileName))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200).withBody("Hello")));

        String extractedValue = textExtractionService.extractAndFetch(FILE_NAME);
        assertEquals("Hello", extractedValue);
        watsonxServer.verify(1, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        watsonxServer.verify(2, getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
    }

    @Test
    void should_throw_exception_when_extraction_timeout_exceeded() throws Exception {

        var outputFileName = FILE_NAME.replace(".pdf", ".txt");
        when(mockAuthenticator.token()).thenReturn("my-super-token");
        when(mockAuthenticator.tokenAsync()).thenReturn(CompletableFuture.completedFuture("my-super-token"));

        watsonxServer.stubFor(post("/ml/v1/text/extractions?version=%s".formatted(API_VERSION))
            .inScenario("long_response")
            .whenScenarioStateIs(Scenario.STARTED)
            .willSetStateTo("firstIteration")
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withHeader("Content-Type", equalTo("application/json"))
            .withHeader("Accept", equalTo("application/json"))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody(TEXT_EXTRACTION_RESPONSE.formatted(PROCESS_EXTRACTION_ID, FILE_NAME, BUCKET_NAME, outputFileName, BUCKET_NAME,
                    "submitted"))
            ));

        watsonxServer.stubFor(get("/ml/v1/text/extractions/%s?version=%s&project_id=%s".formatted(PROCESS_EXTRACTION_ID, API_VERSION, "projectid"))
            .inScenario("long_response")
            .whenScenarioStateIs("firstIteration")
            .willSetStateTo("secondIteration")
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withHeader("Accept", equalTo("application/json"))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody(TEXT_EXTRACTION_RESPONSE.formatted(PROCESS_EXTRACTION_ID, FILE_NAME, BUCKET_NAME, outputFileName, BUCKET_NAME,
                    "running"))
            ));

        watsonxServer.stubFor(get("/ml/v1/text/extractions/%s?version=%s&project_id=%s".formatted(PROCESS_EXTRACTION_ID, API_VERSION, "projectid"))
            .inScenario("long_response")
            .whenScenarioStateIs("secondIteration")
            .willSetStateTo(Scenario.STARTED)
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withHeader("Accept", equalTo("application/json"))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody(TEXT_EXTRACTION_RESPONSE.formatted(PROCESS_EXTRACTION_ID, FILE_NAME, BUCKET_NAME, outputFileName, BUCKET_NAME,
                    "completed"))
            ));

        cosServer.stubFor(get("/%s/%s".formatted(BUCKET_NAME, outputFileName))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200).withBody("Hello")));

        watsonxServer
            .stubFor(delete("/ml/v1/text/extractions/%s?version=%s&project_id=%s".formatted(PROCESS_EXTRACTION_ID, API_VERSION, "projectid"))
                .withHeader("Authorization", equalTo("Bearer my-super-token"))
                .willReturn(aResponse()
                    .withStatus(204)
                ));

        cosServer.stubFor(delete("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200)));

        TextExtractionParameters options = TextExtractionParameters.builder()
            .timeout(Duration.ofMillis(100))
            .removeUploadedFile(true)
            .build();

        var ex = assertThrows(
            TextExtractionException.class,
            () -> textExtractionService.extractAndFetch(FILE_NAME, options));

        assertEquals("Execution to extract test.pdf file took longer than the timeout set by 100 milliseconds",
            ex.getMessage());

        watsonxServer.verify(1, deleteRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
        waitForRequests(cosServer, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))), 1);
        watsonxServer.verify(1, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        watsonxServer.verify(0, getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
        cosServer.verify(1, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
    }

    @Test
    void should_throw_exception_when_extraction_job_fails() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        when(mockAuthenticator.tokenAsync()).thenReturn(CompletableFuture.completedFuture("my-super-token"));

        var outputFileName = FILE_NAME.replace(".pdf", ".txt");
        var file = new File(TextExtractionTest.class.getClassLoader().getResource(FILE_NAME).toURI());

        TextExtractionParameters parameters = TextExtractionParameters.builder()
            .removeOutputFile(true)
            .removeUploadedFile(true)
            .build();

        cosServer.stubFor(put("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200)));

        cosServer.stubFor(delete("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200)));

        watsonxServer.stubFor(post("/ml/v1/text/extractions?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withHeader("Content-Type", equalTo("application/json"))
            .withHeader("Accept", equalTo("application/json"))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody(TEXT_EXTRACTION_RESPONSE.formatted(PROCESS_EXTRACTION_ID, FILE_NAME, BUCKET_NAME, outputFileName, BUCKET_NAME,
                    "submitted"))
            ));

        watsonxServer.stubFor(get("/ml/v1/text/extractions/%s?version=%s&project_id=%s".formatted(PROCESS_EXTRACTION_ID, API_VERSION, "projectid"))
            .inScenario("simulate_failed")
            .whenScenarioStateIs(Scenario.STARTED)
            .willSetStateTo("failed")
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withHeader("Accept", equalTo("application/json"))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody(TEXT_EXTRACTION_RESPONSE.formatted(PROCESS_EXTRACTION_ID, FILE_NAME, BUCKET_NAME, outputFileName, BUCKET_NAME,
                    "running"))
            ));

        watsonxServer.stubFor(get("/ml/v1/text/extractions/%s?version=%s&project_id=%s".formatted(PROCESS_EXTRACTION_ID, API_VERSION, "projectid"))
            .inScenario("simulate_failed")
            .whenScenarioStateIs("failed")
            .willSetStateTo(Scenario.STARTED)
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withHeader("Accept", equalTo("application/json"))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody(TEXT_EXTRACTION_FAIL_RESPONSE.formatted(PROCESS_EXTRACTION_ID, FILE_NAME, outputFileName))
            ));

        var ex = assertThrows(
            TextExtractionException.class,
            () -> textExtractionService.extractAndFetch(FILE_NAME, parameters));

        assertEquals(ex.code(), "file_download_error");
        assertEquals(ex.getMessage(), "error message");

        ex = assertThrows(
            TextExtractionException.class,
            () -> textExtractionService.uploadExtractAndFetch(file, parameters));

        assertEquals(ex.code(), "file_download_error");
        assertEquals(ex.getMessage(), "error message");

        waitForRequests(cosServer, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))), 2);
        watsonxServer.verify(2, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        watsonxServer.verify(4, getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
        cosServer.verify(1, putRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, getRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
        cosServer.verify(2, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
    }

    @Test
    void should_throw_exception_when_bucket_does_not_exist() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");

        var outputFileName = FILE_NAME.replace(".pdf", ".txt");
        var file = new File(TextExtractionTest.class.getClassLoader().getResource(FILE_NAME).toURI());

        cosServer.stubFor(put("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse()
                .withStatus(404)
                .withHeader("Content-Type", "application/xml")
                .withBody("""
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <Error>
                        <Code>NoSuchBucket</Code>
                        <Message>The specified bucket does not exist.</Message>
                        <Resource>/my-bucket-name/test.pdf</Resource>
                        <RequestId>my-request-id</RequestId>
                        <httpStatusCode>404</httpStatusCode>
                    </Error>""")));


        var detail = new com.ibm.watsonx.ai.core.exception.model.WatsonxError.Error("NoSuchBucket", "The specified bucket does not exist.",
            "/my-bucket-name/test.pdf");
        WatsonxError error = new WatsonxError(404, "my-request-id", List.of(detail));

        var ex = assertThrows(
            WatsonxException.class,
            () -> textExtractionService.uploadAndStartExtraction(file));

        assertEquals(error, ex.details().orElseThrow());

        ex = assertThrows(
            WatsonxException.class,
            () -> textExtractionService.uploadExtractAndFetch(file));

        assertEquals(error, ex.details().orElseThrow());

        watsonxServer.verify(0, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        watsonxServer.verify(0, getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
        cosServer.verify(2, putRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, getRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
    }

    @Test
    void should_throw_exception_when_output_file_not_found() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");

        var outputFileName = FILE_NAME.replace(".pdf", ".txt");
        var file = new File(TextExtractionTest.class.getClassLoader().getResource(FILE_NAME).toURI());

        cosServer.stubFor(put("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200)));

        cosServer.stubFor(get("/%s/%s".formatted(BUCKET_NAME, outputFileName))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse()
                .withStatus(404)
                .withHeader("Content-Type", "application/xml")
                .withBody("""
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <Error>
                        <Code>NoSuchKey</Code>
                        <Message>The specified key does not exist.</Message>
                        <Resource>/my-bucket-name/test.pdf</Resource>
                        <RequestId>my-request-id</RequestId>
                        <httpStatusCode>404</httpStatusCode>
                    </Error>""")));

        watsonxServer.stubFor(post("/ml/v1/text/extractions?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withHeader("Content-Type", equalTo("application/json"))
            .withHeader("Accept", equalTo("application/json"))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody(TEXT_EXTRACTION_RESPONSE.formatted(PROCESS_EXTRACTION_ID, FILE_NAME, BUCKET_NAME, outputFileName, BUCKET_NAME,
                    "submitted"))
            ));

        watsonxServer.stubFor(get("/ml/v1/text/extractions/%s?version=%s&project_id=%s".formatted(PROCESS_EXTRACTION_ID, API_VERSION, "projectid"))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withHeader("Accept", equalTo("application/json"))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody(TEXT_EXTRACTION_RESPONSE.formatted(PROCESS_EXTRACTION_ID, FILE_NAME, BUCKET_NAME, outputFileName, BUCKET_NAME,
                    "completed"))
            ));

        var fileEx1 = assertThrows(
            FileNotFoundException.class,
            () -> textExtractionService.extractAndFetch(FILE_NAME));
        assertNotNull(fileEx1.getMessage());
        assertTrue(fileEx1.getMessage().contains("The specified key does not exist."));

        var fileEx2 = assertThrows(
            FileNotFoundException.class,
            () -> textExtractionService.uploadExtractAndFetch(file));
        assertNotNull(fileEx2.getMessage());
        assertTrue(fileEx2.getMessage().contains("The specified key does not exist."));

        watsonxServer.verify(2, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        watsonxServer.verify(2, getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
        cosServer.verify(1, putRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(2, getRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
    }

    @Test
    void should_throw_exception_when_extraction_event_not_found() {

        when(mockAuthenticator.token()).thenReturn("my-super-token");

        watsonxServer.stubFor(get("/ml/v1/text/extractions/%s?version=%s&project_id=%s".formatted(PROCESS_EXTRACTION_ID, API_VERSION, "projectid"))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withHeader("Accept", equalTo("application/json"))
            .willReturn(aResponse()
                .withStatus(404)
                .withHeader("Content-Type", "application/json")
                .withBody("""
                        {
                            "trace": "9ddfccd50f6649d9913810df36578d38",
                            "errors": [
                                {
                                    "code": "text_extraction_event_does_not_exist",
                                    "message": "Text extraction request does not exist."
                                }
                            ],
                            "status_code": 404
                        }
                    """)
            ));

        var ex = assertThrows(WatsonxException.class,
            () -> textExtractionService.fetchExtractionRequest(PROCESS_EXTRACTION_ID));
        assertEquals(WatsonxError.Code.TEXT_EXTRACTION_EVENT_DOES_NOT_EXIST.value(),
            ex.details().orElseThrow().errors().get(0).code());
    }

    @Test
    void should_check_extraction_status_successfully() throws TextExtractionException {

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        var outputFileName = FILE_NAME.replace(".pdf", ".txt");
        var EXPECTED = TEXT_EXTRACTION_RESPONSE.formatted(PROCESS_EXTRACTION_ID, FILE_NAME, BUCKET_NAME, outputFileName, BUCKET_NAME, "completed");

        watsonxServer.stubFor(get("/ml/v1/text/extractions/%s?version=%s&project_id=%s".formatted(PROCESS_EXTRACTION_ID, API_VERSION, "projectid"))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withHeader("Accept", equalTo("application/json"))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody(EXPECTED)
            ));

        TextExtractionResponse response = textExtractionService.fetchExtractionRequest(PROCESS_EXTRACTION_ID);
        JSONAssert.assertEquals(EXPECTED, toJson(response), true);
    }

    @Test
    void should_override_connection_and_bucket_parameters() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");

        var outputFileName = FILE_NAME.replace(".pdf", ".txt");
        var file = new File(TextExtractionTest.class.getClassLoader().getResource(FILE_NAME).toURI());

        String NEW_CONNECTION_ID = "my-new-connection-id";
        String NEW_BUCKET_NAME = "my-new-bucket";

        var parameters = TextExtractionParameters.builder()
            .documentReference(CosReference.of(NEW_CONNECTION_ID, NEW_BUCKET_NAME))
            .resultReference(CosReference.of(NEW_CONNECTION_ID, NEW_BUCKET_NAME))
            .build();

        cosServer.stubFor(put("/%s/%s".formatted(NEW_BUCKET_NAME, FILE_NAME))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200)));

        cosServer.stubFor(get("/%s/%s".formatted(NEW_BUCKET_NAME, outputFileName))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200).withBody("Hello")));

        watsonxServer.stubFor(post("/ml/v1/text/extractions?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withHeader("Content-Type", equalTo("application/json"))
            .withHeader("Accept", equalTo("application/json"))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody("""
                    {
                      "metadata": {
                          "id": "%s",
                          "created_at": "2023-05-02T16:27:51Z",
                          "project_id": "<project-id>"
                      },
                      "entity": {
                          "document_reference": {
                            "type": "connection_asset",
                            "connection": {
                              "id": "%s"
                            },
                            "location": {
                              "file_name": "%s",
                              "bucket": "%s"
                            }
                          },
                        "results_reference": {
                          "type": "connection_asset",
                          "connection": {
                            "id": "%s"
                          },
                          "location": {
                            "file_name": "%s",
                            "bucket": "%s"
                          }
                        },
                        "results": {
                          "status": "submitted",
                          "number_pages_processed": 1,
                          "running_at": "2023-05-02T16:28:03Z",
                          "completed_at": "2023-05-02T16:28:03Z"
                        }
                      }
                    }""".formatted(PROCESS_EXTRACTION_ID, NEW_CONNECTION_ID, FILE_NAME, NEW_BUCKET_NAME, NEW_CONNECTION_ID,
                    outputFileName, BUCKET_NAME))
            ));

        watsonxServer.stubFor(get("/ml/v1/text/extractions/%s?version=%s&project_id=%s".formatted(PROCESS_EXTRACTION_ID, API_VERSION, "projectid"))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withHeader("Accept", equalTo("application/json"))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody("""
                    {
                      "metadata": {
                          "id": "%s",
                          "created_at": "2023-05-02T16:27:51Z",
                          "project_id": "<project-id>"
                      },
                      "entity": {
                          "document_reference": {
                            "type": "connection_asset",
                            "connection": {
                              "id": "%s"
                            },
                            "location": {
                              "file_name": "%s",
                              "bucket": "%s"
                            }
                          },
                        "results_reference": {
                          "type": "connection_asset",
                          "connection": {
                            "id": "%s"
                          },
                          "location": {
                            "file_name": "%s",
                            "bucket": "%s"
                          }
                        },
                        "results": {
                          "status": "completed",
                          "number_pages_processed": 1,
                          "running_at": "2023-05-02T16:28:03Z",
                          "completed_at": "2023-05-02T16:28:03Z"
                        }
                      }
                    }""".formatted(PROCESS_EXTRACTION_ID, NEW_CONNECTION_ID, FILE_NAME, NEW_BUCKET_NAME, NEW_CONNECTION_ID,
                    outputFileName, BUCKET_NAME))
            ));

        assertDoesNotThrow(() -> textExtractionService.extractAndFetch(FILE_NAME, parameters));
        assertDoesNotThrow(() -> textExtractionService.startExtraction(FILE_NAME, parameters));
        assertDoesNotThrow(() -> textExtractionService.uploadAndStartExtraction(file, parameters));
        assertDoesNotThrow(() -> textExtractionService.uploadExtractAndFetch(file, parameters));
    }

    @Test
    void should_delete_file_from_cos_with_retry_on_failure() {

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));

        cosServer.resetAll();

        cosServer.stubFor(delete("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .inScenario("retry")
            .whenScenarioStateIs(Scenario.STARTED)
            .willSetStateTo("retry")
            .willReturn(aResponse()
                .withStatus(403)
                .withHeader("Content-Type", "application/xml")
                .withBody("""
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <Error>
                        <Code>AccessDenied</Code>
                        <Message>Access Denied</Message>
                        <Resource>/example-project-bucket/ciao.pdf</Resource>
                        <RequestId>df887c2b-43c3-4933-a3a1-b0e19e7c2231</RequestId>
                        <httpStatusCode>403</httpStatusCode>
                    </Error>""")));

        cosServer.stubFor(delete("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .inScenario("retry")
            .whenScenarioStateIs("retry")
            .willSetStateTo(Scenario.STARTED)
            .willReturn(aResponse().withStatus(204)));

        assertTrue(assertDoesNotThrow(() -> textExtractionService.deleteFile(BUCKET_NAME, FILE_NAME)));
        cosServer.verify(2, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        verify(mockAuthenticator, times(2)).tokenAsync();
    }

    @Test
    void should_delete_file_with_custom_api_key() {

        var cosAuthenticator = mock(Authenticator.class);
        when(cosAuthenticator.tokenAsync()).thenReturn(CompletableFuture.completedFuture("custom-token"));
        when(cosAuthenticator.scheme()).thenReturn("Bearer");

        cosServer.resetAll();

        var textExtractionService = TextExtractionService.builder()
            .baseUrl("http://localhost:%s".formatted(watsonxServer.getPort()))
            .cosUrl("http://localhost:%s".formatted(cosServer.getPort()))
            .authenticator(mockAuthenticator)
            .cosAuthenticator(cosAuthenticator)
            .projectId("projectid")
            .documentReference(CosReference.of("<connection_id>", BUCKET_NAME))
            .resultReference(CosReference.of("<connection_id>", BUCKET_NAME))
            .logRequests(true)
            .logResponses(true)
            .build();

        cosServer.stubFor(delete("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))
            .withHeader("Authorization", equalTo("Bearer custom-token"))
            .willReturn(aResponse().withStatus(204)));

        assertTrue(assertDoesNotThrow(() -> textExtractionService.deleteFile(BUCKET_NAME, FILE_NAME)));
    }

    @Test
    void should_preserve_cos_bucket_not_found_error_on_delete() {

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));

        cosServer.stubFor(delete("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse()
                .withStatus(404)
                .withHeader("Content-Type", "application/xml")
                .withBody("""
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <Error>
                        <Code>NoSuchBucket</Code>
                        <Message>The specified bucket does not exist.</Message>
                        <Resource>/my-bucket-name/test.pdf</Resource>
                        <RequestId>my-request-id</RequestId>
                        <httpStatusCode>404</httpStatusCode>
                    </Error>""")));

        var error = assertThrows(WatsonxException.class, () -> textExtractionService.deleteFile(BUCKET_NAME, FILE_NAME));
        assertEquals(404, error.statusCode());
        assertEquals("NoSuchBucket", error.details().orElseThrow().errors().get(0).code());
        cosServer.verify(1, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        verify(mockAuthenticator, times(1)).tokenAsync();
    }

    @Test
    void should_delete_file_from_project_bucket_when_result_reference_is_container() throws Exception {

        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("my-super-token"));

        var mockProjectService = mock(ProjectService.class);
        var mockProject = mock(Project.class);
        var mockStorage = mock(ProjectStorage.class);
        var mockProps = mock(ProjectStorageProperties.class);
        when(mockProjectService.findProject("projectid")).thenReturn(Optional.of(mockProject));
        when(mockProject.storage()).thenReturn(mockStorage);
        when(mockStorage.properties()).thenReturn(mockProps);
        when(mockProps.endpointUrl()).thenReturn("http://localhost:%s".formatted(cosServer.getPort()));
        when(mockProps.bucketName()).thenReturn("project-bucket");

        var service = TextExtractionService.builder()
            .baseUrl("http://localhost:%s".formatted(watsonxServer.getPort()))
            .authenticator(mockAuthenticator)
            .projectId("projectid")
            .documentReference(ContainerReference.of())
            .resultReference(ContainerReference.of())
            .projectService(mockProjectService)
            .build();

        cosServer.stubFor(delete("/project-bucket/" + FILE_NAME)
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(204)));

        // bucketName is ignored when resultReference is a ContainerReference.
        assertTrue(service.deleteFile(null, FILE_NAME));
        cosServer.verify(1, deleteRequestedFor(urlEqualTo("/project-bucket/" + FILE_NAME)));

        // The project storage must have been resolved exactly once (cached after first call).
        verify(mockProjectService, times(1)).findProject("projectid");
    }

    @Test
    void should_upload_file_successfully() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        var file = new File(ClassLoader.getSystemResource("test.pdf").toURI());
        cosServer.stubFor(put("/%s/%s".formatted("my-bucket", "test.pdf"))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200)));

        assertTrue(textExtractionService.uploadFile(file));
    }


    @Test
    void should_upload_file_with_different_api_key() throws Exception {

        var cosAuthenticator = mock(Authenticator.class);
        when(cosAuthenticator.token()).thenReturn("my-custom-token");
        when(cosAuthenticator.scheme()).thenReturn("Bearer");

        var textExtractionService = TextExtractionService.builder()
            .baseUrl("http://localhost:%s".formatted(watsonxServer.getPort()))
            .cosUrl("http://localhost:%s".formatted(cosServer.getPort()))
            .authenticator(mockAuthenticator)
            .cosAuthenticator(cosAuthenticator)
            .projectId("projectid")
            .documentReference(CosReference.of("<connection_id>", BUCKET_NAME))
            .resultReference(CosReference.of("<connection_id>", BUCKET_NAME))
            .logRequests(true)
            .logResponses(true)
            .build();

        var file = new File(ClassLoader.getSystemResource("test.pdf").toURI());
        cosServer.stubFor(put("/%s/%s".formatted("my-bucket", "test.pdf"))
            .withHeader("Authorization", equalTo("Bearer my-custom-token"))
            .willReturn(aResponse().withStatus(200)));

        assertTrue(textExtractionService.uploadFile(file));
    }

    @Test
    void should_return_false_when_cos_upload_does_not_respond_200() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        var file = new File(ClassLoader.getSystemResource("test.pdf").toURI());
        cosServer.stubFor(put("/%s/%s".formatted("my-bucket", "test.pdf"))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(201)));

        assertFalse(textExtractionService.uploadFile(file));
    }

    @Test
    @MockitoSettings(strictness = Strictness.LENIENT)
    void should_throw_exception_when_uploading_non_existent_file_to_cos() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        var file = new File("doesnotexist.pdf");
        cosServer.stubFor(put("/%s/%s".formatted("my-bucket", "test.pdf"))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200)));

        TextExtractionException ex = assertThrows(TextExtractionException.class,
            () -> textExtractionService.uploadFile(file));
        assertEquals(ex.code(), "file_not_found");
        assertTrue(ex.getCause() instanceof FileNotFoundException);
    }

    @Test
    void should_retain_uploaded_file_when_the_creation_status_is_uncertain() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        var file = new File(TextExtractionTest.class.getClassLoader().getResource(FILE_NAME).toURI());

        cosServer.stubFor(put("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200)));

        watsonxServer.stubFor(post("/ml/v1/text/extractions?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(500).withBody("{}")));

        TextExtractionParameters parameters = TextExtractionParameters.builder()
            .removeUploadedFile(true)
            .build();

        var ex = assertThrows(WatsonxException.class, () -> textExtractionService.uploadExtractAndFetch(file, parameters));
        assertEquals(500, ex.statusCode());

        cosServer.verify(1, putRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        verify(mockAuthenticator, never()).tokenAsync();
    }


    @ParameterizedTest
    @ValueSource(ints = { 204, 404, 409 })
    void should_delete_uploaded_file_only_when_cancellation_is_confirmed(int cancellationStatus) throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        if (cancellationStatus == 204)
            when(mockAuthenticator.tokenAsync()).thenReturn(CompletableFuture.completedFuture("my-super-token"));
        var outputFileName = FILE_NAME.replace(".pdf", ".txt");
        var file = new File(TextExtractionTest.class.getClassLoader().getResource(FILE_NAME).toURI());

        cosServer.stubFor(put("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200)));

        cosServer.stubFor(delete("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200)));

        watsonxServer.stubFor(post("/ml/v1/text/extractions?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200)
                .withBody(TEXT_EXTRACTION_RESPONSE.formatted(PROCESS_EXTRACTION_ID, FILE_NAME, BUCKET_NAME, outputFileName, BUCKET_NAME,
                    "submitted"))));

        watsonxServer.stubFor(get("/ml/v1/text/extractions/%s?version=%s&project_id=%s".formatted(PROCESS_EXTRACTION_ID, API_VERSION, "projectid"))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(500).withBody("{}")));

        watsonxServer.stubFor(delete("/ml/v1/text/extractions/%s?version=%s&project_id=%s".formatted(PROCESS_EXTRACTION_ID, API_VERSION, "projectid"))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(cancellationStatus)));

        TextExtractionParameters parameters = TextExtractionParameters.builder()
            .removeUploadedFile(true)
            .build();

        var ex = assertThrows(WatsonxException.class, () -> textExtractionService.uploadExtractAndFetch(file, parameters));
        assertEquals(500, ex.statusCode());

        watsonxServer.verify(1, deleteRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
        if (cancellationStatus == 204)
            waitForRequests(cosServer, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))), 1);
        else
            verify(mockAuthenticator, never()).tokenAsync();
    }

    @Test
    void should_throw_exception_when_extraction_response_is_failed_without_results_reference() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        var outputFileName = FILE_NAME.replace(".pdf", ".txt");

        watsonxServer.stubFor(post("/ml/v1/text/extractions?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200)
                .withBody(TEXT_EXTRACTION_RESPONSE.formatted(PROCESS_EXTRACTION_ID, FILE_NAME, BUCKET_NAME, outputFileName, BUCKET_NAME,
                    "submitted"))));

        // FAILED response without any results_reference field.
        watsonxServer.stubFor(get("/ml/v1/text/extractions/%s?version=%s&project_id=%s".formatted(PROCESS_EXTRACTION_ID, API_VERSION, "projectid"))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200)
                .withBody("""
                    {
                      "metadata": { "id": "%s", "created_at": "2023-05-02T16:27:51Z", "project_id": "projectid" },
                      "entity": {
                        "document_reference": {
                          "type": "connection_asset",
                          "connection": { "id": "<connection-id>" },
                          "location": { "file_name": "%s", "bucket": "%s" }
                        },
                        "results": {
                          "error": { "code": "file_download_error", "message": "download failed" },
                          "number_pages_processed": 0,
                          "status": "failed"
                        }
                      }
                    }""".formatted(PROCESS_EXTRACTION_ID, FILE_NAME, BUCKET_NAME))));

        var ex = assertThrows(TextExtractionException.class,
            () -> textExtractionService.extractAndFetch(FILE_NAME));
        assertEquals("file_download_error", ex.code());
        assertEquals("download failed", ex.getMessage());
    }

    @Test
    void should_throw_exception_when_file_is_null() {
        assertThrows(NullPointerException.class, () -> textExtractionService.uploadExtractAndFetch((File) null));
        assertThrows(NullPointerException.class,
            () -> textExtractionService.uploadExtractAndFetch(null, TextExtractionParameters.builder().build()));
        assertThrows(NullPointerException.class, () -> textExtractionService.uploadAndStartExtraction((File) null));
        assertThrows(NullPointerException.class,
            () -> textExtractionService.uploadAndStartExtraction(null, TextExtractionParameters.builder().build()));
        assertThrows(NullPointerException.class, () -> textExtractionService.uploadFile((File) null));
    }

    @Test
    void should_throw_exception_when_file_is_directory(@TempDir java.nio.file.Path tempDir) {
        var dir = tempDir.toFile();

        TextExtractionException ex1 = assertThrows(TextExtractionException.class,
            () -> textExtractionService.uploadExtractAndFetch(dir));
        assertEquals("directory_not_allowed", ex1.code());

        TextExtractionException ex1p = assertThrows(TextExtractionException.class,
            () -> textExtractionService.uploadExtractAndFetch(dir, TextExtractionParameters.builder().build()));
        assertEquals("directory_not_allowed", ex1p.code());

        TextExtractionException ex2 = assertThrows(TextExtractionException.class,
            () -> textExtractionService.uploadAndStartExtraction(dir));
        assertEquals("directory_not_allowed", ex2.code());

        TextExtractionException ex2p = assertThrows(TextExtractionException.class,
            () -> textExtractionService.uploadAndStartExtraction(dir, TextExtractionParameters.builder().build()));
        assertEquals("directory_not_allowed", ex2p.code());

        TextExtractionException ex3 = assertThrows(TextExtractionException.class,
            () -> textExtractionService.uploadFile(dir));
        assertEquals("directory_not_allowed", ex3.code());

        watsonxServer.verify(0, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        cosServer.verify(0, putRequestedFor(urlPathMatching("/.*")));
    }

    @Test
    @MockitoSettings(strictness = Strictness.LENIENT)
    void should_check_null_and_directory_before_resolving_storage_on_container_reference(@TempDir java.nio.file.Path tempDir) {
        var mockProjectService = mock(ProjectService.class);

        TextExtractionService[] holder = new TextExtractionService[1];
        withWatsonxServiceMock(() -> holder[0] = TextExtractionService.builder()
            .baseUrl("http://localhost:%s".formatted(watsonxServer.getPort()))
            .authenticator(mockAuthenticator)
            .projectId("projectid")
            .documentReference(ContainerReference.of())
            .resultReference(ContainerReference.of())
            .projectService(mockProjectService)
            .build());

        var dir = tempDir.toFile();
        var params = TextExtractionParameters.builder().build();

        assertThrows(NullPointerException.class, () -> holder[0].uploadFile((File) null));
        assertThrows(TextExtractionException.class, () -> holder[0].uploadFile(dir));

        assertThrows(NullPointerException.class, () -> holder[0].uploadExtractAndFetch((File) null, params));
        assertThrows(TextExtractionException.class, () -> holder[0].uploadExtractAndFetch(dir, params));

        assertThrows(NullPointerException.class, () -> holder[0].uploadAndStartExtraction((File) null, params));
        assertThrows(TextExtractionException.class, () -> holder[0].uploadAndStartExtraction(dir, params));

        verify(mockProjectService, times(0)).findProject(any());
    }

    @Test
    @MockitoSettings(strictness = Strictness.LENIENT)
    void should_check_null_stream_and_filename_before_resolving_storage_on_container_reference() {
        var mockProjectService = mock(ProjectService.class);

        TextExtractionService[] holder = new TextExtractionService[1];
        withWatsonxServiceMock(() -> holder[0] = TextExtractionService.builder()
            .baseUrl("http://localhost:%s".formatted(watsonxServer.getPort()))
            .authenticator(mockAuthenticator)
            .projectId("projectid")
            .documentReference(ContainerReference.of())
            .resultReference(ContainerReference.of())
            .projectService(mockProjectService)
            .build());

        var params = TextExtractionParameters.builder().build();
        var is = InputStream.nullInputStream();

        assertThrows(NullPointerException.class, () -> holder[0].uploadFile((InputStream) null, "test.pdf"));
        assertThrows(NullPointerException.class, () -> holder[0].uploadFile(is, null));

        assertThrows(NullPointerException.class,
            () -> holder[0].uploadExtractAndFetch((InputStream) null, "test.pdf", params));
        assertThrows(NullPointerException.class, () -> holder[0].uploadExtractAndFetch(is, null, params));

        assertThrows(NullPointerException.class,
            () -> holder[0].uploadAndStartExtraction((InputStream) null, "test.pdf", params));
        assertThrows(NullPointerException.class, () -> holder[0].uploadAndStartExtraction(is, null, params));

        verify(mockProjectService, times(0)).findProject(any());
    }

    @Test
    void should_upload_to_project_bucket_when_per_call_container_reference_overrides_service_cos_reference() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");

        var mockProjectService = mock(ProjectService.class);
        var mockProject = mock(Project.class);
        var mockStorage = mock(ProjectStorage.class);
        var mockProps = mock(ProjectStorageProperties.class);
        when(mockProjectService.findProject("projectid")).thenReturn(Optional.of(mockProject));
        when(mockProject.storage()).thenReturn(mockStorage);
        when(mockStorage.properties()).thenReturn(mockProps);
        when(mockProps.endpointUrl()).thenReturn("http://localhost:%s".formatted(cosServer.getPort()));
        when(mockProps.bucketName()).thenReturn("project-bucket");

        var RESPONSE = """
            {
              "metadata": { "id": "%s", "created_at": "2023-05-02T16:27:51Z", "project_id": "projectid" },
              "entity": {
                "document_reference": { "type": "container", "location": { "path": "test.pdf" } },
                "results_reference": { "type": "container", "location": { "path": "test.txt" } },
                "results": { "status": "submitted", "number_pages_processed": 0 }
              }
            }""".formatted(PROCESS_EXTRACTION_ID);

        // Service has CosReference("cos-bucket") as default documentReference.
        var service = TextExtractionService.builder()
            .baseUrl("http://localhost:%s".formatted(watsonxServer.getPort()))
            .cosUrl("http://localhost:%s".formatted(cosServer.getPort()))
            .authenticator(mockAuthenticator)
            .projectId("projectid")
            .documentReference(CosReference.of("conn-id", "cos-bucket"))
            .resultReference(CosReference.of("conn-id", "cos-bucket"))
            .projectService(mockProjectService)
            .build();

        // Stub PUT on project-bucket - this is where the upload MUST land.
        cosServer.stubFor(put(urlPathMatching("/project-bucket/.*"))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200)));

        watsonxServer.stubFor(post(urlPathEqualTo("/ml/v1/text/extractions"))
            .willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(RESPONSE)));

        TextExtractionParameters parameters = TextExtractionParameters.builder()
            .documentReference(ContainerReference.of())
            .resultReference(ContainerReference.of())
            .build();

        var file = new File(ClassLoader.getSystemResource(FILE_NAME).toURI());
        var response = service.uploadAndStartExtraction(file, parameters);
        assertNotNull(response);

        // Upload went to project-bucket, not to cos-bucket.
        cosServer.verify(1, putRequestedFor(urlPathMatching("/project-bucket/.*")));
        cosServer.verify(0, putRequestedFor(urlPathMatching("/cos-bucket/.*")));
    }

    @Test
    void should_resolve_separate_cos_service_per_project_when_parameters_override_project_id() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");

        var mockProjectService = mock(ProjectService.class);

        var mockProjectA = mock(Project.class);
        var mockStorageA = mock(ProjectStorage.class);
        var mockPropsA = mock(ProjectStorageProperties.class);
        when(mockProjectService.findProject("projectid")).thenReturn(Optional.of(mockProjectA));
        when(mockProjectA.storage()).thenReturn(mockStorageA);
        when(mockStorageA.properties()).thenReturn(mockPropsA);
        when(mockPropsA.endpointUrl()).thenReturn("http://localhost:%s".formatted(cosServer.getPort()));
        when(mockPropsA.bucketName()).thenReturn("bucket-a");

        var mockProjectB = mock(Project.class);
        var mockStorageB = mock(ProjectStorage.class);
        var mockPropsB = mock(ProjectStorageProperties.class);
        when(mockProjectService.findProject("project-b")).thenReturn(Optional.of(mockProjectB));
        when(mockProjectB.storage()).thenReturn(mockStorageB);
        when(mockStorageB.properties()).thenReturn(mockPropsB);
        when(mockPropsB.endpointUrl()).thenReturn("http://localhost:%s".formatted(cosServer.getPort()));
        when(mockPropsB.bucketName()).thenReturn("bucket-b");

        var RESPONSE = """
            {
              "metadata": { "id": "%s", "created_at": "2023-05-02T16:27:51Z", "project_id": "projectid" },
              "entity": {
                "document_reference": { "type": "container", "location": { "path": "test.pdf" } },
                "results_reference": { "type": "container", "location": { "path": "test.txt" } },
                "results": { "status": "submitted", "number_pages_processed": 0 }
              }
            }""".formatted(PROCESS_EXTRACTION_ID);

        var service = TextExtractionService.builder()
            .baseUrl("http://localhost:%s".formatted(watsonxServer.getPort()))
            .authenticator(mockAuthenticator)
            .projectId("projectid")
            .documentReference(ContainerReference.of())
            .resultReference(ContainerReference.of())
            .projectService(mockProjectService)
            .build();

        cosServer.stubFor(put(urlPathMatching("/bucket-a/.*")).willReturn(aResponse().withStatus(200)));
        cosServer.stubFor(put(urlPathMatching("/bucket-b/.*")).willReturn(aResponse().withStatus(200)));
        watsonxServer.stubFor(post(urlPathEqualTo("/ml/v1/text/extractions"))
            .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json").withBody(RESPONSE)));

        var file = new File(ClassLoader.getSystemResource(FILE_NAME).toURI());

        // Default project ("projectid") resolves and caches bucket-a.
        service.uploadAndStartExtraction(file);
        cosServer.verify(1, putRequestedFor(urlPathMatching("/bucket-a/.*")));

        // A per-call override to "project-b" must resolve bucket-b, not reuse the cached bucket-a.
        var overrideParams = TextExtractionParameters.builder().projectId("project-b").build();
        service.uploadAndStartExtraction(file, overrideParams);
        cosServer.verify(1, putRequestedFor(urlPathMatching("/bucket-b/.*")));

        // Back on the default project, the cache must still resolve bucket-a, not the bucket cached for "project-b".
        service.uploadAndStartExtraction(file);
        cosServer.verify(2, putRequestedFor(urlPathMatching("/bucket-a/.*")));
        cosServer.verify(1, putRequestedFor(urlPathMatching("/bucket-b/.*")));

        verify(mockProjectService, times(1)).findProject("projectid");
        verify(mockProjectService, times(1)).findProject("project-b");
    }

    @Test
    void should_still_delete_uploaded_file_when_output_file_not_found() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        when(mockAuthenticator.tokenAsync()).thenReturn(CompletableFuture.completedFuture("my-super-token"));
        var outputFileName = FILE_NAME.replace(".pdf", ".txt");
        var file = new File(TextExtractionTest.class.getClassLoader().getResource(FILE_NAME).toURI());

        cosServer.stubFor(put("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200)));

        cosServer.stubFor(delete("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200)));

        // Output file is missing.
        cosServer.stubFor(get("/%s/%s".formatted(BUCKET_NAME, outputFileName))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse()
                .withStatus(404)
                .withHeader("Content-Type", "application/xml")
                .withBody("""
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <Error>
                        <Code>NoSuchKey</Code>
                        <Message>The specified key does not exist.</Message>
                        <Resource>/%s/%s</Resource>
                        <RequestId>my-request-id</RequestId>
                        <httpStatusCode>404</httpStatusCode>
                    </Error>""".formatted(BUCKET_NAME, outputFileName))));

        watsonxServer.stubFor(post("/ml/v1/text/extractions?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200)
                .withBody(TEXT_EXTRACTION_RESPONSE.formatted(PROCESS_EXTRACTION_ID, FILE_NAME, BUCKET_NAME, outputFileName, BUCKET_NAME,
                    "submitted"))));

        watsonxServer.stubFor(get("/ml/v1/text/extractions/%s?version=%s&project_id=%s".formatted(PROCESS_EXTRACTION_ID, API_VERSION, "projectid"))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200)
                .withBody(TEXT_EXTRACTION_RESPONSE.formatted(PROCESS_EXTRACTION_ID, FILE_NAME, BUCKET_NAME, outputFileName, BUCKET_NAME,
                    "completed"))));

        TextExtractionParameters parameters = TextExtractionParameters.builder()
            .removeUploadedFile(true)
            .build();

        // The call throws because the output file is missing ...
        assertThrows(FileNotFoundException.class,
            () -> textExtractionService.uploadExtractAndFetch(file, parameters));

        // ... but the uploaded file must still have been deleted.
        waitForRequests(cosServer, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))), 1);
        cosServer.verify(1, putRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(1, getRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
        cosServer.verify(1, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
    }

    @Test
    void should_return_result_when_delete_of_uploaded_file_responds_403() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        when(mockAuthenticator.tokenAsync()).thenReturn(CompletableFuture.completedFuture("my-super-token"));
        var outputFileName = FILE_NAME.replace(".pdf", ".txt");
        mockServers(outputFileName, false, false);

        cosServer.stubFor(delete("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse()
                .withStatus(403)
                .withHeader("Content-Type", "application/xml")
                .withBody("""
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <Error>
                        <Code>AccessDenied</Code>
                        <Message>Access Denied</Message>
                        <Resource>/%s/%s</Resource>
                        <RequestId>df887c2b-43c3-4933-a3a1-b0e19e7c2231</RequestId>
                        <httpStatusCode>403</httpStatusCode>
                    </Error>""".formatted(BUCKET_NAME, FILE_NAME))));

        TextExtractionParameters parameters = TextExtractionParameters.builder()
            .removeUploadedFile(true)
            .build();

        var file = new File(TextExtractionTest.class.getClassLoader().getResource(FILE_NAME).toURI());

        // Must succeed: 403 on delete is logged and swallowed.
        String result = textExtractionService.uploadExtractAndFetch(file, parameters);
        assertNotNull(result);
        assertEquals("Hello", result);

        // AccessDenied triggers a token-expiry retry, so two DELETE attempts are expected.
        waitForRequests(cosServer, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))), 2);
        cosServer.verify(1, putRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        cosServer.verify(1, getRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, outputFileName))));
        cosServer.verify(2, deleteRequestedFor(urlEqualTo("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))));
        watsonxServer.verify(1, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        watsonxServer.verify(1, getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
    }

    @Test
    void should_start_extraction_with_container_reference() throws Exception {

        when(mockAuthenticator.token()).thenReturn("token");

        var CONTAINER_EXTRACTION_RESPONSE = """
            {
              "metadata": {
                "id": "%s",
                "created_at": "2023-05-02T16:27:51Z",
                "project_id": "projectid"
              },
              "entity": {
                "document_reference": {
                  "type": "container",
                  "location": { "path": "invoices/q1.pdf" }
                },
                "results_reference": {
                  "type": "container",
                  "location": { "path": "invoices/q1.txt" }
                },
                "results": {
                  "status": "completed",
                  "number_pages_processed": 1,
                  "running_at": "2023-05-02T16:28:03Z",
                  "completed_at": "2023-05-02T16:28:03Z"
                }
              }
            }""";

        var service = TextExtractionService.builder()
            .baseUrl("http://localhost:%s".formatted(watsonxServer.getPort()))
            .authenticator(mockAuthenticator)
            .projectId("projectid")
            .documentReference(ContainerReference.of())
            .resultReference(ContainerReference.of())
            .build();

        watsonxServer.stubFor(post(urlPathEqualTo("/ml/v1/text/extractions"))
            .withRequestBody(equalToJson("""
                {
                  "project_id": "projectid",
                  "document_reference": {
                    "type": "container",
                    "location": { "path": "invoices/q1.pdf" }
                  },
                  "results_reference": {
                    "type": "container",
                    "location": { "path": "invoices/q1.txt" }
                  },
                  "parameters": { "requested_outputs": ["plain_text"] }
                }""", true, false))
            .willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(CONTAINER_EXTRACTION_RESPONSE.formatted(PROCESS_EXTRACTION_ID))));

        var response = service.startExtraction("invoices/q1.pdf");

        assertNotNull(response);
        assertEquals(PROCESS_EXTRACTION_ID, response.metadata().id());
        watsonxServer.verify(postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
    }

    @Test
    void should_upload_file_via_cos_when_document_reference_is_container() throws Exception {

        when(mockAuthenticator.token()).thenReturn("token");

        var CONTAINER_RESPONSE = """
            {
              "metadata": { "id": "%s", "created_at": "2023-05-02T16:27:51Z", "project_id": "projectid" },
              "entity": {
                "document_reference": { "type": "container", "location": { "path": "q1.pdf" } },
                "results_reference": { "type": "container", "location": { "path": "q1.txt" } },
                "results": { "status": "submitted", "number_pages_processed": 0 }
              }
            }""".formatted(PROCESS_EXTRACTION_ID);

        var mockProjectService = mock(ProjectService.class);
        var mockProject = mock(Project.class);
        var mockStorage = mock(ProjectStorage.class);
        var mockProps = mock(ProjectStorageProperties.class);
        when(mockProjectService.findProject("projectid")).thenReturn(Optional.of(mockProject));
        when(mockProject.storage()).thenReturn(mockStorage);
        when(mockStorage.properties()).thenReturn(mockProps);
        when(mockProps.endpointUrl()).thenReturn("http://localhost:%s".formatted(cosServer.getPort()));
        when(mockProps.bucketName()).thenReturn(BUCKET_NAME);

        var service = TextExtractionService.builder()
            .baseUrl("http://localhost:%s".formatted(watsonxServer.getPort()))
            .authenticator(mockAuthenticator)
            .projectId("projectid")
            .documentReference(ContainerReference.of())
            .resultReference(ContainerReference.of())
            .projectService(mockProjectService)
            .build();

        cosServer.stubFor(put(urlPathMatching("/" + BUCKET_NAME + "/.*"))
            .willReturn(aResponse().withStatus(200)));

        watsonxServer.stubFor(post(urlPathEqualTo("/ml/v1/text/extractions"))
            .willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(CONTAINER_RESPONSE)));

        var response = service.uploadAndStartExtraction(new File(
            ClassLoader.getSystemResource(FILE_NAME).toURI()));

        assertNotNull(response);
        assertEquals(PROCESS_EXTRACTION_ID, response.metadata().id());
        cosServer.verify(1, putRequestedFor(urlPathMatching("/" + BUCKET_NAME + "/.*")));
        watsonxServer.verify(1, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        watsonxServer.verify(0, postRequestedFor(urlPathEqualTo("/ml/v1/files")));

        service.uploadFile(new File(ClassLoader.getSystemResource(FILE_NAME).toURI()));
        cosServer.verify(2, putRequestedFor(urlPathMatching("/" + BUCKET_NAME + "/.*")));
        watsonxServer.verify(0, postRequestedFor(urlPathEqualTo("/ml/v1/files")));
    }

    @Test
    void should_start_extraction_with_container_reference_per_call_override() throws Exception {

        when(mockAuthenticator.token()).thenReturn("token");

        var CONTAINER_EXTRACTION_RESPONSE = """
            {
              "metadata": {
                "id": "%s",
                "created_at": "2023-05-02T16:27:51Z",
                "project_id": "projectid"
              },
              "entity": {
                "document_reference": {
                  "type": "container",
                  "location": { "path": "invoices/override.pdf" }
                },
                "results_reference": {
                  "type": "container",
                  "location": { "path": "invoices/override.txt" }
                },
                "results": {
                  "status": "completed",
                  "number_pages_processed": 1,
                  "running_at": "2023-05-02T16:28:03Z",
                  "completed_at": "2023-05-02T16:28:03Z"
                }
              }
            }""";

        var parameters = TextExtractionParameters.builder()
            .documentReference(ContainerReference.of())
            .resultReference(ContainerReference.of())
            .build();

        watsonxServer.stubFor(post(urlPathEqualTo("/ml/v1/text/extractions"))
            .withRequestBody(equalToJson("""
                {
                  "project_id": "projectid",
                  "document_reference": {
                    "type": "container",
                    "location": { "path": "invoices/override.pdf" }
                  },
                  "results_reference": {
                    "type": "container",
                    "location": { "path": "invoices/override.txt" }
                  },
                  "parameters": { "requested_outputs": ["plain_text"] }
                }""", true, false))
            .willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(CONTAINER_EXTRACTION_RESPONSE.formatted(PROCESS_EXTRACTION_ID))));

        var response = textExtractionService.startExtraction("invoices/override.pdf", parameters);

        assertNotNull(response);
        watsonxServer.verify(postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
    }

    @Test
    void should_start_extraction_with_container_reference_and_explicit_output_path() throws Exception {

        when(mockAuthenticator.token()).thenReturn("token");

        var RESPONSE = """
            {
              "metadata": { "id": "%s", "created_at": "2023-05-02T16:27:51Z", "project_id": "projectid" },
              "entity": {
                "document_reference": { "type": "container", "location": { "path": "invoices/q1.pdf" } },
                "results_reference": { "type": "container", "location": { "path": "results/output.txt" } },
                "results": { "status": "completed", "number_pages_processed": 1 }
              }
            }""".formatted(PROCESS_EXTRACTION_ID);

        var service = TextExtractionService.builder()
            .baseUrl("http://localhost:%s".formatted(watsonxServer.getPort()))
            .authenticator(mockAuthenticator)
            .projectId("projectid")
            .documentReference(ContainerReference.of())
            .resultReference(ContainerReference.of())
            .build();

        var parameters = TextExtractionParameters.builder()
            .requestedOutputs(Type.PLAIN_TEXT)
            .outputFileName("results/output.txt")
            .build();

        watsonxServer.stubFor(post(urlPathEqualTo("/ml/v1/text/extractions"))
            .withRequestBody(equalToJson("""
                {
                  "project_id": "projectid",
                  "document_reference": { "type": "container", "location": { "path": "invoices/q1.pdf" } },
                  "results_reference": { "type": "container", "location": { "path": "results/output.txt" } },
                  "parameters": { "requested_outputs": ["plain_text"] }
                }""", true, false))
            .willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(RESPONSE)));

        var response = service.startExtraction("invoices/q1.pdf", parameters);

        assertNotNull(response);
        assertEquals(PROCESS_EXTRACTION_ID, response.metadata().id());
        watsonxServer.verify(postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
    }

    @Test
    void should_start_extraction_with_container_reference_and_directory_output_path() throws Exception {

        when(mockAuthenticator.token()).thenReturn("token");

        var RESPONSE = """
            {
              "metadata": { "id": "%s", "created_at": "2023-05-02T16:27:51Z", "project_id": "projectid" },
              "entity": {
                "document_reference": { "type": "container", "location": { "path": "invoices/q1.pdf" } },
                "results_reference": { "type": "container", "location": { "path": "results/" } },
                "results": { "status": "completed", "number_pages_processed": 1 }
              }
            }""".formatted(PROCESS_EXTRACTION_ID);

        var service = TextExtractionService.builder()
            .baseUrl("http://localhost:%s".formatted(watsonxServer.getPort()))
            .authenticator(mockAuthenticator)
            .projectId("projectid")
            .documentReference(ContainerReference.of())
            .resultReference(ContainerReference.of())
            .build();

        var parameters = TextExtractionParameters.builder()
            .requestedOutputs(Type.PLAIN_TEXT)
            .outputFileName("results/")
            .build();

        watsonxServer.stubFor(post(urlPathEqualTo("/ml/v1/text/extractions"))
            .withRequestBody(equalToJson("""
                {
                  "project_id": "projectid",
                  "document_reference": { "type": "container", "location": { "path": "invoices/q1.pdf" } },
                  "results_reference": { "type": "container", "location": { "path": "results/invoices/q1.txt" } },
                  "parameters": { "requested_outputs": ["plain_text"] }
                }""", true, false))
            .willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(RESPONSE)));

        var response = service.startExtraction("invoices/q1.pdf", parameters);

        assertNotNull(response);
        assertEquals(PROCESS_EXTRACTION_ID, response.metadata().id());
        watsonxServer.verify(postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
    }

    @Test
    void should_start_extraction_with_container_reference_and_multi_output() throws Exception {

        when(mockAuthenticator.token()).thenReturn("token");

        var RESPONSE = """
            {
              "metadata": { "id": "%s", "created_at": "2023-05-02T16:27:51Z", "project_id": "projectid" },
              "entity": {
                "document_reference": { "type": "container", "location": { "path": "invoices/q1.pdf" } },
                "results_reference": { "type": "container", "location": { "path": "test/" } },
                "results": { "status": "completed", "number_pages_processed": 1 }
              }
            }""".formatted(PROCESS_EXTRACTION_ID);

        var service = TextExtractionService.builder()
            .baseUrl("http://localhost:%s".formatted(watsonxServer.getPort()))
            .authenticator(mockAuthenticator)
            .projectId("projectid")
            .documentReference(ContainerReference.of())
            .resultReference(ContainerReference.of())
            .build();

        var parameters = TextExtractionParameters.builder()
            .requestedOutputs(Type.PLAIN_TEXT, Type.JSON, Type.HTML)
            .outputFileName("test/")
            .build();

        watsonxServer.stubFor(post(urlPathEqualTo("/ml/v1/text/extractions"))
            .withRequestBody(equalToJson("""
                {
                  "project_id": "projectid",
                  "document_reference": { "type": "container", "location": { "path": "invoices/q1.pdf" } },
                  "results_reference": { "type": "container", "location": { "path": "test/" } },
                  "parameters": { "requested_outputs": ["plain_text", "assembly", "html"] }
                }""", true, false))
            .willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(RESPONSE)));

        var response = service.startExtraction("invoices/q1.pdf", parameters);

        assertNotNull(response);
        assertEquals(PROCESS_EXTRACTION_ID, response.metadata().id());
        watsonxServer.verify(postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
    }

    @Test
    void should_extract_and_fetch_with_container_references() throws Exception {

        when(mockAuthenticator.token()).thenReturn("token");

        var CONTAINER_COMPLETED_RESPONSE = """
            {
              "metadata": { "id": "%s", "created_at": "2023-05-02T16:27:51Z", "project_id": "projectid" },
              "entity": {
                "document_reference": { "type": "container", "location": { "path": "invoices/q1.pdf" } },
                "results_reference": { "type": "container", "location": { "path": "invoices/q1.txt" } },
                "results": {
                  "status": "%s",
                  "number_pages_processed": 1,
                  "running_at": "2023-05-02T16:28:03Z",
                  "completed_at": "2023-05-02T16:28:03Z"
                }
              }
            }""";

        var mockProjectService = mock(ProjectService.class);
        var mockProject = mock(Project.class);
        var mockStorage = mock(ProjectStorage.class);
        var mockProps = mock(ProjectStorageProperties.class);
        when(mockProjectService.findProject("projectid")).thenReturn(Optional.of(mockProject));
        when(mockProject.storage()).thenReturn(mockStorage);
        when(mockStorage.properties()).thenReturn(mockProps);
        when(mockProps.endpointUrl()).thenReturn("http://localhost:%s".formatted(cosServer.getPort()));
        when(mockProps.bucketName()).thenReturn(BUCKET_NAME);

        var service = TextExtractionService.builder()
            .baseUrl("http://localhost:%s".formatted(watsonxServer.getPort()))
            .authenticator(mockAuthenticator)
            .projectId("projectid")
            .documentReference(ContainerReference.of())
            .resultReference(ContainerReference.of())
            .projectService(mockProjectService)
            .build();

        watsonxServer.stubFor(post(urlPathEqualTo("/ml/v1/text/extractions"))
            .willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(CONTAINER_COMPLETED_RESPONSE.formatted(PROCESS_EXTRACTION_ID, "submitted"))));

        watsonxServer.stubFor(get(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID))
            .willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(CONTAINER_COMPLETED_RESPONSE.formatted(PROCESS_EXTRACTION_ID, "completed"))));

        cosServer.stubFor(get(urlPathEqualTo("/" + BUCKET_NAME + "/invoices/q1.txt"))
            .willReturn(aResponse().withStatus(200)
                .withBody("Extracted content")));

        var result = service.extractAndFetch("invoices/q1.pdf");

        assertNotNull(result);
        assertEquals("Extracted content", result);
        watsonxServer.verify(1, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        watsonxServer.verify(getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
        cosServer.verify(1, getRequestedFor(urlPathEqualTo("/" + BUCKET_NAME + "/invoices/q1.txt")));
        watsonxServer.verify(0, getRequestedFor(urlPathEqualTo("/ml/v1/files")));
    }

    @Test
    void should_upload_and_read_space_container_files_using_the_space_bucket() throws Exception {
        when(mockAuthenticator.token()).thenReturn("token");
        watsonxServer.stubFor(get(urlEqualTo("/v2/spaces/my-space?include=everything"))
            .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json").withBody("""
                {"entity": {"storage": {"type": "bmcos_object_storage", "properties": {
                    "endpoint_url": "https://example.invalid", "bucket_name": "space-bucket"
                }}}}
                """)));
        cosServer.stubFor(put("/space-bucket/report.pdf").willReturn(aResponse().withStatus(200)));
        cosServer.stubFor(get("/space-bucket/report.txt").willReturn(aResponse().withStatus(200).withBody("Report")));

        var platformUrl = "http://localhost:" + watsonxServer.getPort();
        var service = TextExtractionService.builder()
            .baseUrl(platformUrl)
            .platformUrl(platformUrl)
            .cosUrl("http://localhost:" + cosServer.getPort())
            .authenticator(mockAuthenticator)
            .spaceId("my-space")
            .documentReference(ContainerReference.of())
            .resultReference(ContainerReference.of())
            .build();

        assertTrue(service.uploadFile(new ByteArrayInputStream(new byte[] { 1 }), "report.pdf"));
        assertEquals("Report", service.readFile(null, "report.txt"));
        watsonxServer.verify(1, getRequestedFor(urlPathEqualTo("/v2/spaces/my-space")));
    }

    @Test
    void should_use_the_fixed_input_path_and_the_server_output_path() throws Exception {
        when(mockAuthenticator.token()).thenReturn("token");
        when(mockAuthenticator.tokenAsync()).thenReturn(completedFuture("token"));
        var projectService = mock(ProjectService.class);
        var storage = new ProjectStorage("bmcos_object_storage", null, new ProjectStorageProperties("project-bucket", null,
            "http://localhost:" + cosServer.getPort(), null));
        when(projectService.findProject("project-id")).thenReturn(Optional.of(Project.builder().storage(storage).build()));
        var service = TextExtractionService.builder()
            .baseUrl("http://localhost:" + watsonxServer.getPort())
            .projectId("project-id")
            .authenticator(mockAuthenticator)
            .documentReference(ContainerReference.of("fixed/report.pdf"))
            .resultReference(ContainerReference.of())
            .projectService(projectService)
            .build();
        watsonxServer.stubFor(post(urlPathEqualTo("/ml/v1/text/extractions"))
            .withRequestBody(equalToJson("""
                {"project_id": "project-id", "document_reference": {
                    "type": "container", "location": {"path": "fixed/report.pdf"}
                }, "results_reference": {"type": "container", "location": {"path": "fixed/report.txt"}},
                "parameters": {"requested_outputs": ["plain_text"]}}
                """))
            .willReturn(aResponse().withStatus(201).withBody("""
                {"metadata": {"id": "job-id"}, "entity": {"results": {"status": "completed"},
                    "results_reference": {"type": "container", "location": {"path": "server/report.txt"}}}}
                """)));
        var fixedObject = "/project-bucket/fixed/report.pdf";
        var actualResult = "/project-bucket/server/report.txt";
        var otherObject = "/project-bucket/caller.pdf";
        cosServer.stubFor(put(urlEqualTo(fixedObject)).willReturn(aResponse().withStatus(200)));
        cosServer.stubFor(delete(urlEqualTo(fixedObject)).willReturn(aResponse().withStatus(204)));
        cosServer.stubFor(get(urlEqualTo(actualResult)).willReturn(aResponse().withStatus(200).withBody("Extracted content")));
        cosServer.stubFor(delete(urlEqualTo(actualResult)).willReturn(aResponse().withStatus(204)));
        var parameters = TextExtractionParameters.builder().removeUploadedFile(true).removeOutputFile(true).build();

        var result = service.uploadExtractAndFetch(new ByteArrayInputStream(new byte[] { 1 }), "caller.pdf", parameters);

        assertEquals("Extracted content", result);
        waitForRequests(cosServer, deleteRequestedFor(urlEqualTo(fixedObject)), 1);
        waitForRequests(cosServer, deleteRequestedFor(urlEqualTo(actualResult)), 1);
        cosServer.verify(1, putRequestedFor(urlEqualTo(fixedObject)));
        cosServer.verify(0, putRequestedFor(urlEqualTo(otherObject)));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo(otherObject)));
        cosServer.verify(0, getRequestedFor(urlEqualTo("/project-bucket/fixed/report.txt")));
    }

    @Test
    void should_reject_automatic_cleanup_for_the_same_source_and_output_path() {
        var service = TextExtractionService.builder()
            .baseUrl("http://localhost:" + watsonxServer.getPort())
            .projectId("project-id")
            .authenticator(mockAuthenticator)
            .documentReference(ContainerReference.of("fixed/report.txt"))
            .resultReference(ContainerReference.of())
            .build();

        var parameters = TextExtractionParameters.builder().removeUploadedFile(true).build();
        assertThrows(IllegalArgumentException.class, () -> service.extractAndFetch("caller.pdf", parameters));
        watsonxServer.verify(0, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
    }

    @Test
    void should_distinguish_cancellation_from_permanent_deletion() {
        when(mockAuthenticator.token()).thenReturn("my-super-token");
        watsonxServer.stubFor(delete(urlPathEqualTo("/ml/v1/text/extractions/job-id"))
            .willReturn(aResponse().withStatus(204)));

        assertTrue(textExtractionService.cancelRequest("job-id"));
        assertTrue(textExtractionService.deleteRequestPermanently("job-id"));

        watsonxServer.verify(1, deleteRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/job-id"))
            .withQueryParam("hard_delete", absent()));
        watsonxServer.verify(1, deleteRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/job-id"))
            .withQueryParam("hard_delete", equalTo("true")));
    }

    @Test
    void should_resolve_cos_service_lazily_via_project_service_when_container_reference_used() throws Exception {
        var mockProjectService = mock(ProjectService.class);
        var mockProject = mock(Project.class);
        var mockStorage = mock(ProjectStorage.class);
        var mockProps = mock(ProjectStorageProperties.class);
        when(mockProjectService.findProject("projectid")).thenReturn(Optional.of(mockProject));
        when(mockProject.storage()).thenReturn(mockStorage);
        when(mockStorage.properties()).thenReturn(mockProps);
        when(mockProps.endpointUrl()).thenReturn("http://localhost:%s".formatted(cosServer.getPort()));
        when(mockProps.bucketName()).thenReturn(BUCKET_NAME);

        cosServer.stubFor(put("/" + BUCKET_NAME + "/f.pdf").willReturn(aResponse().withStatus(200)));

        TextExtractionService[] holder = new TextExtractionService[1];
        withWatsonxServiceMock(() -> holder[0] = TextExtractionService.builder()
            .baseUrl("http://localhost:%s".formatted(watsonxServer.getPort()))
            .authenticator(mockAuthenticator)
            .projectId("projectid")
            .documentReference(ContainerReference.of())
            .resultReference(ContainerReference.of())
            .projectService(mockProjectService)
            .build());
        var service = holder[0];

        // uploadFile triggers lazy COS resolution on first call
        assertTrue(service.uploadFile(new ByteArrayInputStream(new byte[0]), "f.pdf"));

        // A second call should reuse the cached COS instance - only one findProject call
        assertTrue(service.uploadFile(new ByteArrayInputStream(new byte[0]), "f.pdf"));
        verify(mockProjectService, times(1)).findProject("projectid");
    }

    @Test
    void should_throw_when_upload_called_with_container_reference_and_no_region_nor_project_service() {
        TextExtractionService[] holder = new TextExtractionService[1];
        withWatsonxServiceMock(() -> holder[0] = TextExtractionService.builder()
            .baseUrl("http://localhost:%s".formatted(watsonxServer.getPort()))
            .authenticator(mockAuthenticator)
            .projectId("projectid")
            .documentReference(ContainerReference.of())
            .resultReference(ContainerReference.of())
            .build());

        var ex = assertThrows(IllegalStateException.class,
            () -> holder[0].uploadFile(new ByteArrayInputStream(new byte[0]), "f.pdf"));
        assertTrue(ex.getMessage().contains("ProjectService"));
    }

    @Test
    void should_cleanup_via_cos_ref_override_on_timeout() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        when(mockAuthenticator.tokenAsync()).thenReturn(CompletableFuture.completedFuture("my-super-token"));

        var service = TextExtractionService.builder()
            .baseUrl("http://localhost:%s".formatted(watsonxServer.getPort()))
            .cosUrl("http://localhost:%s".formatted(cosServer.getPort()))
            .authenticator(mockAuthenticator)
            .projectId("projectid")
            .documentReference(CosReference.of("conn-id", "cos-bucket"))
            .resultReference(CosReference.of("conn-id", "cos-bucket"))
            .build();

        watsonxServer.stubFor(post(urlPathEqualTo("/ml/v1/text/extractions"))
            .willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(TEXT_EXTRACTION_RESPONSE.formatted(PROCESS_EXTRACTION_ID,
                    FILE_NAME, "override-bucket", FILE_NAME.replace(".pdf", ".txt"), "override-bucket", "submitted"))));

        watsonxServer.stubFor(get(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID))
            .willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(TEXT_EXTRACTION_RESPONSE.formatted(PROCESS_EXTRACTION_ID,
                    FILE_NAME, "override-bucket", FILE_NAME.replace(".pdf", ".txt"), "override-bucket", "running"))));

        watsonxServer.stubFor(delete(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID))
            .willReturn(aResponse().withStatus(204)));

        cosServer.stubFor(delete("/override-bucket/" + FILE_NAME)
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200)));

        TextExtractionParameters parameters = TextExtractionParameters.builder()
            .documentReference(CosReference.of("conn-id", "override-bucket"))
            .resultReference(CosReference.of("conn-id", "override-bucket"))
            .timeout(Duration.ofMillis(100))
            .removeUploadedFile(true)
            .build();

        assertThrows(TextExtractionException.class,
            () -> service.extractAndFetch(FILE_NAME, parameters));

        watsonxServer.verify(1, deleteRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
        waitForRequests(cosServer, deleteRequestedFor(urlEqualTo("/override-bucket/" + FILE_NAME)), 1);
        cosServer.verify(1, deleteRequestedFor(urlEqualTo("/override-bucket/" + FILE_NAME)));
        cosServer.verify(0, deleteRequestedFor(urlEqualTo("/cos-bucket/" + FILE_NAME)));
    }

    @Test
    void should_throw_early_when_upload_extract_fetch_file_and_container_not_resolvable() throws Exception {

        TextExtractionService[] holder = new TextExtractionService[1];
        withWatsonxServiceMock(() -> holder[0] = TextExtractionService.builder()
            .baseUrl("http://localhost:%s".formatted(watsonxServer.getPort()))
            .authenticator(mockAuthenticator)
            .projectId("projectid")
            .documentReference(ContainerReference.of())
            .resultReference(ContainerReference.of())
            .build());

        var file = new File(ClassLoader.getSystemResource(FILE_NAME).toURI());

        var ex = assertThrows(IllegalStateException.class,
            () -> holder[0].uploadExtractAndFetch(file));
        assertTrue(ex.getMessage().contains("ProjectService"));

        watsonxServer.verify(0, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        cosServer.verify(0, putRequestedFor(urlPathMatching("/.*")));
    }

    @Test
    void should_throw_early_when_upload_and_start_extraction_stream_and_container_not_resolvable() throws Exception {

        TextExtractionService[] holder = new TextExtractionService[1];
        withWatsonxServiceMock(() -> holder[0] = TextExtractionService.builder()
            .baseUrl("http://localhost:%s".formatted(watsonxServer.getPort()))
            .authenticator(mockAuthenticator)
            .projectId("projectid")
            .documentReference(ContainerReference.of())
            .resultReference(ContainerReference.of())
            .build());

        var ex = assertThrows(IllegalStateException.class,
            () -> holder[0].uploadAndStartExtraction(new ByteArrayInputStream(new byte[0]), "f.pdf"));
        assertTrue(ex.getMessage().contains("ProjectService"));

        watsonxServer.verify(0, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        cosServer.verify(0, putRequestedFor(urlPathMatching("/.*")));
    }

    @Test
    void should_interrupt_extraction_restore_flag_and_delete_job() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        when(mockAuthenticator.tokenAsync()).thenReturn(CompletableFuture.completedFuture("my-super-token"));

        var outputFileName = FILE_NAME.replace(".pdf", ".txt");

        // POST returns "running" so the poll loop never exits by itself.
        watsonxServer.stubFor(post("/ml/v1/text/extractions?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200)
                .withBody(TEXT_EXTRACTION_RESPONSE.formatted(PROCESS_EXTRACTION_ID, FILE_NAME, BUCKET_NAME, outputFileName, BUCKET_NAME,
                    "running"))));

        watsonxServer.stubFor(get("/ml/v1/text/extractions/%s?version=%s&project_id=%s".formatted(PROCESS_EXTRACTION_ID, API_VERSION, "projectid"))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200)
                .withBody(TEXT_EXTRACTION_RESPONSE.formatted(PROCESS_EXTRACTION_ID, FILE_NAME, BUCKET_NAME, outputFileName, BUCKET_NAME,
                    "running"))));

        watsonxServer.stubFor(delete("/ml/v1/text/extractions/%s?version=%s&project_id=%s".formatted(PROCESS_EXTRACTION_ID, API_VERSION, "projectid"))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(204)));

        TextExtractionException[] result = new TextExtractionException[1];
        boolean[] interruptFlag = new boolean[1];

        var thread = new Thread(() -> {
            try {
                textExtractionService.extractAndFetch(FILE_NAME);
            } catch (TextExtractionException e) {
                result[0] = e;
            } catch (FileNotFoundException e) {
                throw new RuntimeException(e);
            } finally {
                interruptFlag[0] = Thread.currentThread().isInterrupted();
            }
        });
        thread.start();

        // Wait until the poll loop has fired at least one GET, then wait for the thread to
        // enter TIMED_WAITING (inside Thread.sleep in the poll loop) before interrupting.
        // This avoids a race where interrupt() fires while HttpClient is still reading the
        // HTTP response, which would throw a different exception from the sleep interruption.
        waitForRequests(watsonxServer, getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)), 1);
        waitForTimedWaiting(thread, 5_000);
        thread.interrupt();
        thread.join(5_000);
        assertFalse(thread.isAlive());

        assertNotNull(result[0]);
        assertEquals("interrupted", result[0].code());
        assertTrue(interruptFlag[0], "interrupt flag must be restored on the calling thread");
        watsonxServer.verify(1, deleteRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
    }

    @Test
    void should_delete_from_project_bucket_when_container_reference_used_with_remove_uploaded_file() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        when(mockAuthenticator.tokenAsync()).thenReturn(CompletableFuture.completedFuture("my-super-token"));

        var outputFileName = FILE_NAME.replace(".pdf", ".txt");

        var mockProjectService = mock(ProjectService.class);
        var mockProject = mock(Project.class);
        var mockStorage = mock(ProjectStorage.class);
        var mockProps = mock(ProjectStorageProperties.class);
        when(mockProjectService.findProject("projectid")).thenReturn(Optional.of(mockProject));
        when(mockProject.storage()).thenReturn(mockStorage);
        when(mockStorage.properties()).thenReturn(mockProps);
        when(mockProps.endpointUrl()).thenReturn("http://localhost:%s".formatted(cosServer.getPort()));
        when(mockProps.bucketName()).thenReturn("project-bucket");

        var CONTAINER_RESPONSE = """
            {
              "metadata": { "id": "%s", "created_at": "2023-05-02T16:27:51Z", "project_id": "projectid" },
              "entity": {
                "document_reference": { "type": "container", "location": { "path": "%s" } },
                "results_reference": { "type": "container", "location": { "path": "%s" } },
                "results": { "status": "%%s", "number_pages_processed": 1 }
              }
            }""".formatted(PROCESS_EXTRACTION_ID, FILE_NAME, outputFileName);

        var service = TextExtractionService.builder()
            .baseUrl("http://localhost:%s".formatted(watsonxServer.getPort()))
            .authenticator(mockAuthenticator)
            .projectId("projectid")
            .documentReference(ContainerReference.of())
            .resultReference(ContainerReference.of())
            .projectService(mockProjectService)
            .build();

        // PUT and DELETE must both target the exact same project-bucket/test.pdf path.
        // GET goes to project-bucket/test.txt (the output file).
        cosServer.stubFor(put("/project-bucket/" + FILE_NAME)
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200)));

        cosServer.stubFor(delete("/project-bucket/" + FILE_NAME)
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(204)));

        cosServer.stubFor(get("/project-bucket/" + outputFileName)
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200).withBody("Extracted text")));

        watsonxServer.stubFor(post(urlPathEqualTo("/ml/v1/text/extractions"))
            .willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(CONTAINER_RESPONSE.formatted("submitted"))));

        watsonxServer.stubFor(get(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID))
            .willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(CONTAINER_RESPONSE.formatted("completed"))));

        var file = new File(ClassLoader.getSystemResource(FILE_NAME).toURI());
        TextExtractionParameters parameters = TextExtractionParameters.builder()
            .removeUploadedFile(true)
            .build();

        var text = service.uploadExtractAndFetch(file, parameters);
        assertEquals("Extracted text", text);

        // Upload and cleanup must both hit the same exact key; GET must fetch the output file.
        cosServer.verify(1, putRequestedFor(urlEqualTo("/project-bucket/" + FILE_NAME)));
        waitForRequests(cosServer, deleteRequestedFor(urlEqualTo("/project-bucket/" + FILE_NAME)), 1);
        cosServer.verify(1, deleteRequestedFor(urlEqualTo("/project-bucket/" + FILE_NAME)));
        cosServer.verify(1, getRequestedFor(urlEqualTo("/project-bucket/" + outputFileName)));
    }

    @Test
    void should_clear_interrupt_flag_before_resolving_project_storage_during_cleanup() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        when(mockAuthenticator.tokenAsync()).thenReturn(CompletableFuture.completedFuture("my-super-token"));

        var outputFileName = FILE_NAME.replace(".pdf", ".txt");

        AtomicBoolean interruptedDuringFindProject = new AtomicBoolean(false);

        var mockProjectService = mock(ProjectService.class);
        var mockProject = mock(Project.class);
        var mockStorage = mock(ProjectStorage.class);
        var mockProps = mock(ProjectStorageProperties.class);
        when(mockProjectService.findProject("projectid")).thenAnswer(inv -> {
            interruptedDuringFindProject.set(Thread.currentThread().isInterrupted());
            return Optional.of(mockProject);
        });
        when(mockProject.storage()).thenReturn(mockStorage);
        when(mockStorage.properties()).thenReturn(mockProps);
        when(mockProps.endpointUrl()).thenReturn("http://localhost:%s".formatted(cosServer.getPort()));
        when(mockProps.bucketName()).thenReturn("project-bucket");

        var service = TextExtractionService.builder()
            .baseUrl("http://localhost:%s".formatted(watsonxServer.getPort()))
            .authenticator(mockAuthenticator)
            .projectId("projectid")
            .documentReference(ContainerReference.of())
            .resultReference(ContainerReference.of())
            .projectService(mockProjectService)
            .build();

        // POST returns "running" so the poll loop never exits on its own.
        watsonxServer.stubFor(post("/ml/v1/text/extractions?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200)
                .withBody(TEXT_EXTRACTION_RESPONSE.formatted(PROCESS_EXTRACTION_ID, FILE_NAME, BUCKET_NAME, outputFileName, BUCKET_NAME,
                    "running"))));

        watsonxServer.stubFor(get("/ml/v1/text/extractions/%s?version=%s&project_id=%s".formatted(PROCESS_EXTRACTION_ID, API_VERSION, "projectid"))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200)
                .withBody(TEXT_EXTRACTION_RESPONSE.formatted(PROCESS_EXTRACTION_ID, FILE_NAME, BUCKET_NAME, outputFileName, BUCKET_NAME,
                    "running"))));

        watsonxServer.stubFor(delete("/ml/v1/text/extractions/%s?version=%s&project_id=%s".formatted(PROCESS_EXTRACTION_ID, API_VERSION, "projectid"))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(204)));

        cosServer.stubFor(delete("/project-bucket/" + FILE_NAME)
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(204)));

        TextExtractionException[] result = new TextExtractionException[1];
        boolean[] interruptFlag = new boolean[1];

        var thread = new Thread(() -> {
            try {
                service.extractAndFetch(FILE_NAME, TextExtractionParameters.builder()
                    .removeUploadedFile(true)
                    .build());
            } catch (TextExtractionException e) {
                result[0] = e;
            } catch (FileNotFoundException e) {
                throw new RuntimeException(e);
            } finally {
                interruptFlag[0] = Thread.currentThread().isInterrupted();
            }
        });
        thread.start();

        // Wait until the poll loop has fired at least one GET, then wait for TIMED_WAITING
        // so the interrupt lands inside Thread.sleep (not inside HttpClient.send).
        waitForRequests(watsonxServer, getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)), 1);
        waitForTimedWaiting(thread, 5_000);
        thread.interrupt();
        thread.join(5_000);
        assertFalse(thread.isAlive());

        assertNotNull(result[0]);
        assertEquals("interrupted", result[0].code());
        assertTrue(interruptFlag[0], "interrupt flag must be restored on the calling thread");

        // The interrupt flag must have been cleared before findProject was invoked.
        assertFalse(interruptedDuringFindProject.get(), "findProject must not see the interrupt flag set");

        // The uploaded file must have been deleted from the project bucket.
        waitForRequests(cosServer, deleteRequestedFor(urlEqualTo("/project-bucket/" + FILE_NAME)), 1);
        cosServer.verify(1, deleteRequestedFor(urlEqualTo("/project-bucket/" + FILE_NAME)));
        watsonxServer.verify(1, deleteRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
    }

    @Test
    void should_return_result_even_when_cleanup_throws_during_container_reference_cleanup() throws Exception {

        when(mockAuthenticator.token()).thenReturn("my-super-token");
        when(mockAuthenticator.tokenAsync()).thenReturn(CompletableFuture.completedFuture("my-super-token"));

        var outputFileName = FILE_NAME.replace(".pdf", ".txt");

        var mockProjectService = mock(ProjectService.class);
        when(mockProjectService.findProject("projectid")).thenThrow(new RuntimeException("storage unavailable"));

        var COS_RESPONSE = TEXT_EXTRACTION_RESPONSE.formatted(
            PROCESS_EXTRACTION_ID, FILE_NAME, BUCKET_NAME, outputFileName, BUCKET_NAME, "%s");

        var service = TextExtractionService.builder()
            .baseUrl("http://localhost:%s".formatted(watsonxServer.getPort()))
            .cosUrl("http://localhost:%s".formatted(cosServer.getPort()))
            .authenticator(mockAuthenticator)
            .projectId("projectid")
            .documentReference(ContainerReference.of())
            .resultReference(CosReference.of("<connection_id>", BUCKET_NAME))
            .projectService(mockProjectService)
            .build();

        cosServer.stubFor(get("/%s/%s".formatted(BUCKET_NAME, outputFileName))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200).withBody("Extracted text")));

        watsonxServer.stubFor(post(urlPathEqualTo("/ml/v1/text/extractions"))
            .willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(COS_RESPONSE.formatted("submitted"))));

        watsonxServer.stubFor(get(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID))
            .willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(COS_RESPONSE.formatted("completed"))));

        TextExtractionParameters parameters = TextExtractionParameters.builder()
            .removeUploadedFile(true)
            .build();

        // POST and GET complete. Cleanup (getOrResolveCosService) throws. Result must still be returned.
        String text = service.extractAndFetch(FILE_NAME, parameters);
        assertEquals("Extracted text", text);

        watsonxServer.verify(1, postRequestedFor(urlPathEqualTo("/ml/v1/text/extractions")));
        watsonxServer.verify(1, getRequestedFor(urlPathEqualTo("/ml/v1/text/extractions/" + PROCESS_EXTRACTION_ID)));
    }

    @Nested
    class UploadReplay extends AbstractDocumentUploadReplayTest {

        private TextExtractionRestClient client;

        @BeforeEach
        void createClient() {
            client =
                TextExtractionRestClient.builder().baseUrl(wireMock.getRuntimeInfo().getHttpBaseUrl())
                    .cosUrl(wireMock.getRuntimeInfo().getHttpBaseUrl())
                    .version(API_VERSION).timeout(Duration.ofSeconds(10)).authenticator(mockAuthenticator).build();
        }

        @Override
        protected boolean upload(UploadRequest request) {
            return client.upload(request);
        }
    }


    private static Stream<Arguments> incompleteCosJsonErrors() {
        return Stream.of("application/json", "application/problem+json", "Application/JSON")
            .flatMap(contentType -> Stream.of("{}", "{\"message\":\"Not found\"}")
                .map(body -> Arguments.of(contentType, body)));
    }

    private void mockServers(String outputFileName, boolean deleteUploadedFile, boolean deleteOutputFile) {

        // Mock the upload local file operation.
        cosServer.stubFor(put("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200)));

        // Mock extracted file result.
        cosServer.stubFor(get("/%s/%s".formatted(BUCKET_NAME, outputFileName))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .willReturn(aResponse().withStatus(200).withBody("Hello")));


        if (deleteUploadedFile) {
            // Mock delete uploaded file.
            cosServer.stubFor(delete("/%s/%s".formatted(BUCKET_NAME, FILE_NAME))
                .withHeader("Authorization", equalTo("Bearer my-super-token"))
                .willReturn(aResponse().withStatus(200)));
        }

        if (deleteOutputFile) {
            // Mock delete extracted file.
            cosServer.stubFor(delete("/%s/%s".formatted(BUCKET_NAME, outputFileName))
                .withHeader("Authorization", equalTo("Bearer my-super-token"))
                .willReturn(aResponse().withStatus(200)));
        }

        // Mock start extraction.
        watsonxServer.stubFor(post("/ml/v1/text/extractions?version=%s".formatted(API_VERSION))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withHeader("Content-Type", equalTo("application/json"))
            .withHeader("Accept", equalTo("application/json"))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody(TEXT_EXTRACTION_RESPONSE.formatted(PROCESS_EXTRACTION_ID, FILE_NAME, BUCKET_NAME, outputFileName, BUCKET_NAME,
                    "submitted"))
            ));

        // Mock result extraction.
        watsonxServer.stubFor(get("/ml/v1/text/extractions/%s?version=%s&project_id=%s".formatted(PROCESS_EXTRACTION_ID, API_VERSION, "projectid"))
            .withHeader("Authorization", equalTo("Bearer my-super-token"))
            .withHeader("Accept", equalTo("application/json"))
            .willReturn(aResponse()
                .withStatus(200)
                .withBody(TEXT_EXTRACTION_RESPONSE.formatted(PROCESS_EXTRACTION_ID, FILE_NAME, BUCKET_NAME, outputFileName, BUCKET_NAME,
                    "completed"))
            ));
    }

}
