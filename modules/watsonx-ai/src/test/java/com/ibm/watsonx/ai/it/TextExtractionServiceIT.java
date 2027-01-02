/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.it;

import static java.util.Objects.nonNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.FileNotFoundException;
import java.time.Duration;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.parallel.ResourceLock;
import com.ibm.watsonx.ai.CloudRegion;
import com.ibm.watsonx.ai.core.auth.ibmcloud.IBMCloudAuthenticator;
import com.ibm.watsonx.ai.core.exception.WatsonxException;
import com.ibm.watsonx.ai.project.ProjectService;
import com.ibm.watsonx.ai.textprocessing.ContainerReference;
import com.ibm.watsonx.ai.textprocessing.CosReference;
import com.ibm.watsonx.ai.textprocessing.Language;
import com.ibm.watsonx.ai.textprocessing.Mode;
import com.ibm.watsonx.ai.textprocessing.textextraction.TextExtractionDeleteParameters;
import com.ibm.watsonx.ai.textprocessing.textextraction.TextExtractionParameters;
import com.ibm.watsonx.ai.textprocessing.textextraction.TextExtractionParameters.Type;
import com.ibm.watsonx.ai.textprocessing.textextraction.TextExtractionService;

@EnabledIfEnvironmentVariable(named = "WATSONX_API_KEY", matches = ".+")
@EnabledIfEnvironmentVariable(named = "WATSONX_PROJECT_ID", matches = ".+")
@EnabledIfEnvironmentVariable(named = "WATSONX_URL", matches = ".+")
public class TextExtractionServiceIT extends DocumentFixturesTest {

    static final String API_KEY = System.getenv("WATSONX_API_KEY");
    static final String COS_API_KEY = System.getenv("CLOUD_OBJECT_STORAGE_API_KEY");
    static final String PROJECT_ID = System.getenv("WATSONX_PROJECT_ID");
    static final String URL = System.getenv("WATSONX_URL");
    static final String DOCUMENT_REFERENCE_CONNECTION_ID = System.getenv("WATSONX_DOCUMENT_REFERENCE_CONNECTION_ID");
    static final String DOCUMENT_REFERENCE_BUCKET = System.getenv("WATSONX_DOCUMENT_REFERENCE_BUCKET");
    static final String RESULTS_REFERENCE_CONNECTION_ID = System.getenv("WATSONX_RESULTS_REFERENCE_CONNECTION_ID");
    static final String RESULTS_REFERENCE_BUCKET = System.getenv("WATSONX_RESULTS_REFERENCE_BUCKET");
    static final String CLOUD_OBJECT_STORAGE_URL = System.getenv("CLOUD_OBJECT_STORAGE_URL");

    @Nested
    @EnabledIfEnvironmentVariable(named = "WATSONX_DOCUMENT_REFERENCE_CONNECTION_ID", matches = ".+")
    @EnabledIfEnvironmentVariable(named = "WATSONX_DOCUMENT_REFERENCE_BUCKET", matches = ".+")
    @EnabledIfEnvironmentVariable(named = "WATSONX_RESULTS_REFERENCE_CONNECTION_ID", matches = ".+")
    @EnabledIfEnvironmentVariable(named = "WATSONX_RESULTS_REFERENCE_BUCKET", matches = ".+")
    @EnabledIfEnvironmentVariable(named = "CLOUD_OBJECT_STORAGE_URL", matches = ".+")
    @ResourceLock("watsonx-cos-document-bucket")
    class WithCosReference {

        final TextExtractionService textExtractionService = TextExtractionService.builder()
            .baseUrl(URL)
            .apiKey(API_KEY)
            .projectId(PROJECT_ID)
            .cosUrl(CLOUD_OBJECT_STORAGE_URL)
            .cosAuthenticator(nonNull(COS_API_KEY) ? IBMCloudAuthenticator.withKey(COS_API_KEY) : IBMCloudAuthenticator.withKey(API_KEY))
            .documentReference(CosReference.of(DOCUMENT_REFERENCE_CONNECTION_ID, DOCUMENT_REFERENCE_BUCKET))
            .resultReference(CosReference.of(RESULTS_REFERENCE_CONNECTION_ID, RESULTS_REFERENCE_BUCKET))
            .logRequests(true)
            .logResponses(true)
            .timeout(Duration.ofMinutes(5))
            .build();

        @Test
        void should_upload_file_and_complete_extraction_successfully() throws Exception {

            var file = documentFile("test.pdf");

            var parameters = TextExtractionParameters.builder()
                .languages(Language.ENGLISH)
                .build();

            var response = textExtractionService.uploadAndStartExtraction(file, parameters);
            assertNotNull(response.entity());
            assertNull(response.entity().custom());
            assertNotNull(response.entity().documentReference().connection());
            assertNotNull(response.entity().documentReference().connection().id());
            assertNotNull(response.entity().resultsReference().connection());
            assertNotNull(response.entity().resultsReference().connection().id());
            assertNotNull(response.entity().parameters());
            assertNotNull(response.entity().parameters().languages());
            assertTrue(response.entity().parameters().languages().size() == 1);
            assertNotNull(response.entity().results());
            assertNotNull(response.entity().results().status());
            assertNotNull(response.entity().results().numberPagesProcessed());
            assertNotNull(response.metadata().id());
            assertNotNull(response.metadata().createdAt());
            assertNotNull(response.metadata().projectId());

            var status = response.entity().results().status();
            while (!status.equals("failed") && !status.equals("completed")) {
                Thread.sleep(2000);
                response = textExtractionService.fetchExtractionRequest(response.metadata().id());
                status = response.entity().results().status();
            }

            assertEquals("completed", status);
            assertNotNull(response.entity());
            assertNull(response.entity().custom());
            assertNotNull(response.entity().documentReference().connection());
            assertNotNull(response.entity().documentReference().connection().id());
            assertNotNull(response.entity().resultsReference().connection());
            assertNotNull(response.entity().resultsReference().connection().id());
            assertNotNull(response.entity().parameters());
            assertNotNull(response.entity().parameters().languages());
            assertTrue(response.entity().parameters().languages().size() == 1);
            assertNotNull(response.entity().results());
            assertNotNull(response.entity().results().completedAt());
            assertNotNull(response.entity().results().location());
            assertNotNull(response.entity().results().runningAt());
            assertNotNull(response.entity().results().status());
            assertNotNull(response.entity().results().numberPagesProcessed());
            assertNotNull(response.metadata().id());
            assertNotNull(response.metadata().createdAt());
            assertNotNull(response.metadata().modifiedAt());
            assertNotNull(response.metadata().projectId());

            assertTrue(textExtractionService.deleteFile(RESULTS_REFERENCE_BUCKET, objectName("test.txt")));
            assertTrue(textExtractionService.deleteFile(DOCUMENT_REFERENCE_BUCKET, objectName("test.pdf")));
        }

        @Test
        void should_upload_extract_and_fetch_text_from_file_correctly() throws Exception {

            var file = documentFile("test.pdf");

            var parameters = TextExtractionParameters.builder()
                .languages(Language.ENGLISH)
                .build();

            var text = textExtractionService.uploadExtractAndFetch(file, parameters);
            assertTrue(text.contains("PDF TEST"));
            assertTrue(textExtractionService.readFile(RESULTS_REFERENCE_BUCKET, objectName("test.txt")).contains("PDF TEST"));
            assertTrue(textExtractionService.deleteFile(RESULTS_REFERENCE_BUCKET, objectName("test.txt")));
            assertTrue(textExtractionService.deleteFile(DOCUMENT_REFERENCE_BUCKET, objectName("test.pdf")));
            assertThrows(FileNotFoundException.class, () -> textExtractionService.readFile(RESULTS_REFERENCE_BUCKET, objectName("test.txt")));
            assertThrows(FileNotFoundException.class, () -> textExtractionService.readFile(DOCUMENT_REFERENCE_BUCKET, objectName("test.pdf")));

            parameters = TextExtractionParameters.builder()
                .mode(Mode.HIGH_QUALITY)
                .removeUploadedFile(true)
                .removeOutputFile(true)
                .build();

            text = textExtractionService.uploadExtractAndFetch(file, parameters);
            assertTrue(text.contains("PDF TEST"));

            // Wait for async deletion
            Thread.sleep(1000);
            assertThrows(FileNotFoundException.class, () -> textExtractionService.readFile(RESULTS_REFERENCE_BUCKET, objectName("test.txt")));
            assertThrows(FileNotFoundException.class, () -> textExtractionService.readFile(DOCUMENT_REFERENCE_BUCKET, objectName("test.pdf")));
        }

        @Test
        void should_delete_extraction_request_successfully() throws Exception {

            var file = documentFile("test.pdf");

            var parameters = TextExtractionParameters.builder()
                .languages(Language.ENGLISH)
                .build();

            var response = textExtractionService.uploadAndStartExtraction(file, parameters);
            assertTrue(
                textExtractionService.deleteRequest(
                    response.metadata().id(),
                    TextExtractionDeleteParameters.builder()
                        .hardDelete(true)
                        .build()
                )
            );

            var ex = assertThrows(WatsonxException.class, () -> textExtractionService.fetchExtractionRequest(response.metadata().id()));
            assertEquals(404, ex.statusCode());
        }

        @Test
        void should_upload_extract_and_fetch_text_from_inputstream_correctly() throws Exception {

            var filename = objectName("test.pdf");
            var inputstream = ClassLoader.getSystemResourceAsStream("test.pdf");

            var parameters = TextExtractionParameters.builder()
                .languages(Language.ENGLISH)
                .build();

            var text = textExtractionService.uploadExtractAndFetch(inputstream, filename);
            assertTrue(text.contains("PDF TEST"));
            assertTrue(textExtractionService.readFile(RESULTS_REFERENCE_BUCKET, objectName("test.txt")).contains("PDF TEST"));
            assertTrue(textExtractionService.deleteFile(RESULTS_REFERENCE_BUCKET, objectName("test.txt")));
            assertTrue(textExtractionService.deleteFile(DOCUMENT_REFERENCE_BUCKET, objectName("test.pdf")));
            assertThrows(FileNotFoundException.class, () -> textExtractionService.readFile(RESULTS_REFERENCE_BUCKET, objectName("test.txt")));
            assertThrows(FileNotFoundException.class, () -> textExtractionService.readFile(DOCUMENT_REFERENCE_BUCKET, objectName("test.pdf")));

            parameters = TextExtractionParameters.builder()
                .mode(Mode.HIGH_QUALITY)
                .removeUploadedFile(true)
                .removeOutputFile(true)
                .build();

            inputstream = ClassLoader.getSystemResourceAsStream("test.pdf");
            text = textExtractionService.uploadExtractAndFetch(inputstream, filename, parameters);
            assertTrue(text.contains("PDF TEST"));

            // Wait for async deletion
            Thread.sleep(1000);
            assertThrows(FileNotFoundException.class, () -> textExtractionService.readFile(RESULTS_REFERENCE_BUCKET, objectName("test.txt")));
            assertThrows(FileNotFoundException.class, () -> textExtractionService.readFile(DOCUMENT_REFERENCE_BUCKET, objectName("test.pdf")));
        }

        @Test
        void should_upload_inputstream_and_start_extraction_successfully() throws Exception {

            var filename = objectName("test.pdf");
            var inputstream = ClassLoader.getSystemResourceAsStream("test.pdf");

            var parameters = TextExtractionParameters.builder()
                .languages(Language.ENGLISH)
                .build();

            var response = textExtractionService.uploadAndStartExtraction(inputstream, filename, parameters);
            assertNotNull(response.metadata().id());
            assertNotNull(response.entity().results().status());

            var status = response.entity().results().status();
            while (!status.equals("failed") && !status.equals("completed")) {
                Thread.sleep(2000);
                response = textExtractionService.fetchExtractionRequest(response.metadata().id());
                status = response.entity().results().status();
            }

            assertEquals("completed", status);
            assertTrue(textExtractionService.deleteFile(RESULTS_REFERENCE_BUCKET, objectName("test.txt")));
            assertTrue(textExtractionService.deleteFile(DOCUMENT_REFERENCE_BUCKET, objectName("test.pdf")));
        }

        @Test
        void should_upload_file_via_inputstream_successfully() throws Exception {

            var filename = objectName("test.pdf");
            var inputstream = ClassLoader.getSystemResourceAsStream("test.pdf");
            assertTrue(textExtractionService.uploadFile(inputstream, filename));
            assertTrue(textExtractionService.deleteFile(DOCUMENT_REFERENCE_BUCKET, objectName("test.pdf")));
        }

        @Test
        void should_generate_multiple_output_formats_for_extraction_request() throws Exception {

            var file = documentFile("test.pdf");

            var parameters = TextExtractionParameters.builder()
                .requestedOutputs(Type.PLAIN_TEXT, Type.JSON, Type.HTML)
                .outputFileName(objectName("test/"))
                .build();

            assertTrue(textExtractionService.uploadFile(file));
            var response = textExtractionService.startExtraction(objectName("test.pdf"), parameters);
            var status = response.entity().results().status();
            while (!status.equals("failed") && !status.equals("completed")) {
                Thread.sleep(2000);
                response = textExtractionService.fetchExtractionRequest(response.metadata().id());
                status = response.entity().results().status();
            }

            assertEquals("completed", status);
            assertTrue(textExtractionService.readFile(RESULTS_REFERENCE_BUCKET, objectName("test/assembly.html")).contains("PDF TEST"));
            assertTrue(textExtractionService.readFile(RESULTS_REFERENCE_BUCKET, objectName("test/assembly.json")).contains("PDF TEST"));
            assertEquals("PDF TEST", textExtractionService.readFile(RESULTS_REFERENCE_BUCKET, objectName("test/plain.txt")));
            assertTrue(textExtractionService.deleteFile(RESULTS_REFERENCE_BUCKET, objectName("test/assembly.html")));
            assertTrue(textExtractionService.deleteFile(RESULTS_REFERENCE_BUCKET, objectName("test/assembly.json")));
            assertTrue(textExtractionService.deleteFile(RESULTS_REFERENCE_BUCKET, objectName("test/plain.txt")));
            assertTrue(textExtractionService.deleteFile(DOCUMENT_REFERENCE_BUCKET, objectName("test.pdf")));
        }

        @Test
        void should_perform_ocr_and_return_text() throws Exception {

            var file = documentFile("ocr.jpg");
            var parameters = TextExtractionParameters.builder()
                .mode(Mode.HIGH_QUALITY)
                .requestedOutputs(Type.PLAIN_TEXT)
                .outputFileName(objectName("test_ocr.txt"))
                .removeUploadedFile(true)
                .removeOutputFile(true)
                .build();

            var text = textExtractionService.uploadExtractAndFetch(file, parameters);
            assertEquals("OCR TEST", text);

            // Wait for async deletion
            Thread.sleep(1000);
            assertThrows(FileNotFoundException.class, () -> textExtractionService.readFile(DOCUMENT_REFERENCE_BUCKET, objectName("ocr.jpg")));
            assertThrows(FileNotFoundException.class, () -> textExtractionService.readFile(RESULTS_REFERENCE_BUCKET, objectName("test_ocr.txt")));
        }
    }

    @Nested
    class WithContainerReference {

        final TextExtractionService textExtractionService = TextExtractionService.builder()
            .baseUrl(URL)
            .apiKey(API_KEY)
            .projectId(PROJECT_ID)
            .documentReference(ContainerReference.container())
            .resultReference(ContainerReference.container())
            .logRequests(true)
            .logResponses(true)
            .timeout(Duration.ofMinutes(5))
            .build();

        @Test
        void should_upload_file_and_complete_extraction_successfully() throws Exception {

            var file = documentFile("test.pdf");

            var parameters = TextExtractionParameters.builder()
                .languages(Language.ENGLISH)
                .build();

            var response = textExtractionService.uploadAndStartExtraction(file, parameters);
            assertNotNull(response.entity());
            assertNotNull(response.entity().results());
            assertNotNull(response.entity().results().status());
            assertNotNull(response.metadata().id());
            assertNotNull(response.metadata().createdAt());
            assertNotNull(response.metadata().projectId());

            var status = response.entity().results().status();
            while (!status.equals("failed") && !status.equals("completed")) {
                Thread.sleep(2000);
                response = textExtractionService.fetchExtractionRequest(response.metadata().id());
                status = response.entity().results().status();
            }

            assertEquals("completed", status);
            assertNotNull(response.entity().results().completedAt());
            assertNotNull(response.entity().results().runningAt());
            assertNotNull(response.entity().results().numberPagesProcessed());
            assertNotNull(response.metadata().modifiedAt());

            assertTrue(textExtractionService.deleteFile(null, objectName("test.txt")));
            assertTrue(textExtractionService.deleteFile(null, objectName("test.pdf")));
        }

        @Test
        void should_upload_extract_and_fetch_text_from_file_correctly() throws Exception {

            var file = documentFile("test.pdf");

            var parameters = TextExtractionParameters.builder()
                .languages(Language.ENGLISH)
                .removeUploadedFile(true)
                .removeOutputFile(true)
                .build();

            var text = textExtractionService.uploadExtractAndFetch(file, parameters);
            assertTrue(text.contains("PDF TEST"));

            // Wait for async deletion
            Thread.sleep(1000);
            assertThrows(FileNotFoundException.class, () -> textExtractionService.readFile(null, objectName("test.txt")));
            assertThrows(FileNotFoundException.class, () -> textExtractionService.readFile(null, objectName("test.pdf")));
        }

        @Test
        void should_upload_extract_and_fetch_text_from_inputstream_correctly() throws Exception {

            var filename = objectName("test.pdf");
            var inputstream = ClassLoader.getSystemResourceAsStream("test.pdf");

            var parameters = TextExtractionParameters.builder()
                .languages(Language.ENGLISH)
                .removeUploadedFile(true)
                .removeOutputFile(true)
                .build();

            var text = textExtractionService.uploadExtractAndFetch(inputstream, filename, parameters);
            assertTrue(text.contains("PDF TEST"));

            // Wait for async deletion
            Thread.sleep(1000);
            assertThrows(FileNotFoundException.class, () -> textExtractionService.readFile(null, objectName("test.txt")));
            assertThrows(FileNotFoundException.class, () -> textExtractionService.readFile(null, objectName("test.pdf")));
        }

        @Test
        void should_upload_inputstream_and_start_extraction_successfully() throws Exception {

            var filename = objectName("test.pdf");
            var inputstream = ClassLoader.getSystemResourceAsStream("test.pdf");

            var parameters = TextExtractionParameters.builder()
                .languages(Language.ENGLISH)
                .build();

            var response = textExtractionService.uploadAndStartExtraction(inputstream, filename, parameters);
            assertNotNull(response.metadata().id());
            assertNotNull(response.entity().results().status());

            var status = response.entity().results().status();
            while (!status.equals("failed") && !status.equals("completed")) {
                Thread.sleep(2000);
                response = textExtractionService.fetchExtractionRequest(response.metadata().id());
                status = response.entity().results().status();
            }

            assertEquals("completed", status);

            assertTrue(textExtractionService.deleteFile(null, objectName("test.txt")));
            assertTrue(textExtractionService.deleteFile(null, objectName("test.pdf")));
        }

        @Test
        void should_start_extraction_for_already_present_file() throws Exception {

            var file = documentFile("test.pdf");
            assertTrue(textExtractionService.uploadFile(file));

            var response = textExtractionService.startExtraction(objectName("test.pdf"));
            assertNotNull(response.metadata().id());
            assertNotNull(response.entity().results().status());

            var status = response.entity().results().status();
            while (!status.equals("failed") && !status.equals("completed")) {
                Thread.sleep(2000);
                response = textExtractionService.fetchExtractionRequest(response.metadata().id());
                status = response.entity().results().status();
            }

            assertEquals("completed", status);

            assertTrue(textExtractionService.deleteFile(null, objectName("test.txt")));
            assertTrue(textExtractionService.deleteFile(null, objectName("test.pdf")));
        }

        @Test
        void should_upload_file_via_inputstream_successfully() throws Exception {

            var filename = objectName("test.pdf");
            var inputstream = ClassLoader.getSystemResourceAsStream("test.pdf");
            assertTrue(textExtractionService.uploadFile(inputstream, filename));
            assertTrue(textExtractionService.deleteFile(null, filename));
        }

        @Test
        void should_delete_extraction_request_successfully() throws Exception {

            var file = documentFile("test.pdf");

            var response = textExtractionService.uploadAndStartExtraction(file);
            assertTrue(
                textExtractionService.deleteRequest(
                    response.metadata().id(),
                    TextExtractionDeleteParameters.builder()
                        .hardDelete(true)
                        .build()
                )
            );

            var ex = assertThrows(WatsonxException.class, () -> textExtractionService.fetchExtractionRequest(response.metadata().id()));
            assertEquals(404, ex.statusCode());
        }

        @Test
        void should_perform_ocr_and_return_text() throws Exception {

            var file = documentFile("ocr.jpg");
            var parameters = TextExtractionParameters.builder()
                .mode(Mode.HIGH_QUALITY)
                .requestedOutputs(Type.PLAIN_TEXT)
                .outputFileName(objectName("test_ocr.txt"))
                .removeUploadedFile(true)
                .removeOutputFile(true)
                .build();

            var text = textExtractionService.uploadExtractAndFetch(file, parameters);
            assertEquals("OCR TEST", text);

            // Wait for async deletion
            Thread.sleep(1000);
            assertThrows(FileNotFoundException.class, () -> textExtractionService.readFile(null, objectName("ocr.jpg")));
            assertThrows(FileNotFoundException.class, () -> textExtractionService.readFile(null, objectName("test_ocr.txt")));
        }

        @Test
        void should_extract_and_fetch_using_already_present_file() throws Exception {

            var file = documentFile("test.pdf");

            assertTrue(textExtractionService.uploadFile(file));

            var parameters = TextExtractionParameters.builder()
                .removeOutputFile(true)
                .build();

            var text = textExtractionService.extractAndFetch(objectName("test.pdf"), parameters);
            assertTrue(text.contains("PDF TEST"));

            // Wait for async deletion
            Thread.sleep(1000);
            assertThrows(FileNotFoundException.class, () -> textExtractionService.readFile(null, objectName("test.txt")));
        }

        @Test
        void should_generate_multiple_output_formats_for_extraction_request() throws Exception {

            var file = documentFile("test.pdf");
            var bucket = ProjectService.builder()
                .apiKey(API_KEY)
                .baseUrl(CloudRegion.DALLAS)
                .build()
                .findProject(PROJECT_ID)
                .map(f -> f.storage().properties().bucketName())
                .orElseThrow();

            var parameters = TextExtractionParameters.builder()
                .requestedOutputs(Type.PLAIN_TEXT, Type.JSON, Type.HTML)
                .outputFileName(objectName("test/"))
                .build();

            assertTrue(textExtractionService.uploadFile(file));
            var response = textExtractionService.startExtraction(objectName("test.pdf"), parameters);
            var status = response.entity().results().status();
            while (!status.equals("failed") && !status.equals("completed")) {
                Thread.sleep(2000);
                response = textExtractionService.fetchExtractionRequest(response.metadata().id());
                status = response.entity().results().status();
            }

            assertEquals("completed", status);
            assertTrue(textExtractionService.readFile(bucket, objectName("test/assembly.html")).contains("PDF TEST"));
            assertTrue(textExtractionService.readFile(bucket, objectName("test/assembly.json")).contains("PDF TEST"));
            assertEquals("PDF TEST", textExtractionService.readFile(bucket, objectName("test/plain.txt")));
            assertTrue(textExtractionService.deleteFile(bucket, objectName("test/assembly.html")));
            assertTrue(textExtractionService.deleteFile(bucket, objectName("test/assembly.json")));
            assertTrue(textExtractionService.deleteFile(bucket, objectName("test/plain.txt")));
            assertTrue(textExtractionService.deleteFile(bucket, objectName("test.pdf")));
        }
    }
}
