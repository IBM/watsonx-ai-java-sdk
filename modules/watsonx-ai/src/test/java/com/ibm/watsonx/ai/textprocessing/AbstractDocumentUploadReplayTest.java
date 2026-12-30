/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.textprocessing;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Answers.RETURNS_SELF;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.ibm.watsonx.ai.AbstractWatsonxTest;
import com.ibm.watsonx.ai.textprocessing.storage.cos.CosStorageRestClient;

public abstract class AbstractDocumentUploadReplayTest extends AbstractWatsonxTest {

    private static final String CONTENT = "complete document content";
    private static final String UPLOAD_PATH = "/bucket/folder/document.pdf";

    @TempDir
    Path inputDirectory;

    @BeforeEach
    protected void authenticate() {
        when(mockAuthenticator.token()).thenReturn("token");
    }

    @Test
    protected void should_replay_legacy_upload_after_transient_failure() throws Exception {
        stubRetry(503, "text/plain", "Unavailable");
        var inputFile = Files.writeString(inputDirectory.resolve("document.pdf"), CONTENT);

        try (var input = Files.newInputStream(inputFile)) {
            assertFalse(input.markSupported());
            assertTrue(upload(UploadRequest.of("request", "bucket", input, "folder/document.pdf")));
        }

        wireMock.verify(2, putRequestedFor(urlEqualTo(UPLOAD_PATH)).withRequestBody(equalTo(CONTENT))
            .withHeader("Watsonx-AI-SDK-Request-Id", equalTo("request")));
    }

    @Test
    protected void should_replay_legacy_upload_after_token_expiration() throws Exception {
        when(mockAuthenticator.token()).thenReturn("expired", "fresh");
        stubRetry(401, "application/json", """
            {"errors":[{"code":"authentication_token_expired","message":"Token expired"}]}
            """);
        var inputFile = Files.writeString(inputDirectory.resolve("document.pdf"), CONTENT);

        try (var input = Files.newInputStream(inputFile)) {
            assertTrue(upload(UploadRequest.of("request", "bucket", input, "folder/document.pdf")));
        }

        wireMock.verify(2, putRequestedFor(urlEqualTo(UPLOAD_PATH)).withRequestBody(equalTo(CONTENT)));
        wireMock.verify(1, putRequestedFor(urlEqualTo(UPLOAD_PATH)).withHeader("Authorization", equalTo("Bearer fresh")));
    }

    @Test
    protected void should_keep_uploads_scoped_to_each_bucket() {
        wireMock.stubFor(put("/first/document.pdf").willReturn(aResponse().withStatus(200)));
        wireMock.stubFor(put("/second/document.pdf").willReturn(aResponse().withStatus(200)));

        assertTrue(upload(request("first", "first content")));
        assertTrue(upload(request("second", "second content")));
        assertTrue(upload(request("first", "third content")));

        wireMock.verify(1, putRequestedFor(urlEqualTo("/first/document.pdf")).withRequestBody(equalTo("first content")));
        wireMock.verify(1, putRequestedFor(urlEqualTo("/second/document.pdf")).withRequestBody(equalTo("second content")));
        wireMock.verify(1, putRequestedFor(urlEqualTo("/first/document.pdf")).withRequestBody(equalTo("third content")));
    }

    @Test
    protected void should_initialize_other_buckets_while_an_upload_client_factory_waits() throws Exception {
        var firstClient = mock(CosStorageRestClient.class);
        var secondClient = mock(CosStorageRestClient.class);
        when(firstClient.upload(eq("request"), any(InputStream.class), eq("document.pdf"))).thenReturn(true);
        when(secondClient.upload(eq("request"), any(InputStream.class), eq("document.pdf"))).thenReturn(true);
        var firstBuildStarted = new CountDownLatch(1);
        var releaseFirstBuild = new CountDownLatch(1);
        var workers = Executors.newFixedThreadPool(2);

        try {
            var first = workers.submit(() -> uploadWithBuilder(request("first", "first content"), () -> {
                firstBuildStarted.countDown();
                assertTrue(assertDoesNotThrow(() -> releaseFirstBuild.await(10, SECONDS)));
                return firstClient;
            }));

            assertTrue(firstBuildStarted.await(5, SECONDS));
            var second = workers.submit(() -> uploadWithBuilder(request("second", "second content"), () -> secondClient));
            assertTrue(second.get(5, SECONDS));

            releaseFirstBuild.countDown();
            assertTrue(first.get(5, SECONDS));

            try (var providers = mockStatic(CosStorageRestClient.class)) {
                providers.when(CosStorageRestClient::builder).thenThrow(new AssertionError("Expected a cached COS upload client"));
                assertTrue(upload(request("first", "third content")));
                assertTrue(upload(request("second", "fourth content")));
            }

            verify(firstClient, times(2)).upload(eq("request"), any(InputStream.class), eq("document.pdf"));
            verify(secondClient, times(2)).upload(eq("request"), any(InputStream.class), eq("document.pdf"));
        } finally {
            releaseFirstBuild.countDown();
            workers.shutdownNow();
        }
    }

    private boolean uploadWithBuilder(UploadRequest request, Supplier<CosStorageRestClient> factory) {
        var builder = mock(TestBuilder.class, RETURNS_SELF);
        when(builder.build()).thenAnswer(invocation -> factory.get());
        try (var providers = mockStatic(CosStorageRestClient.class)) {
            providers.when(CosStorageRestClient::builder).thenReturn(builder);
            return upload(request);
        }
    }

    private UploadRequest request(String bucket, String content) {
        return UploadRequest.of("request", bucket, new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)), "document.pdf");
    }

    protected abstract boolean upload(UploadRequest request);

    private void stubRetry(int status, String contentType, String body) {
        wireMock.stubFor(put(UPLOAD_PATH).inScenario("upload-retry").whenScenarioStateIs(Scenario.STARTED).willSetStateTo("retry")
            .willReturn(aResponse().withStatus(status).withHeader("Content-Type", contentType).withBody(body)));
        wireMock.stubFor(put(UPLOAD_PATH).inScenario("upload-retry").whenScenarioStateIs("retry")
            .willReturn(aResponse().withStatus(200)));
    }

    private abstract static class TestBuilder extends CosStorageRestClient.Builder<TestBuilder> {}
}
