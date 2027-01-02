/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.file;

import static com.ibm.watsonx.ai.core.HttpUtils.encodePathSegment;
import static com.ibm.watsonx.ai.core.Json.fromJson;
import static java.util.Objects.nonNull;
import static java.util.Objects.requireNonNull;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.ibm.watsonx.ai.core.Json;
import com.ibm.watsonx.ai.core.factory.HttpClientFactory;
import com.ibm.watsonx.ai.core.http.AsyncHttpClient;
import com.ibm.watsonx.ai.core.http.MultipartBody;
import com.ibm.watsonx.ai.core.http.SyncHttpClient;
import com.ibm.watsonx.ai.core.http.interceptors.LoggerInterceptor.LogMode;
import com.ibm.watsonx.ai.core.internal.CancellableFutures;

/**
 * Default implementation of the {@link FileRestClient} abstract class.
 */
final class DefaultRestClient extends FileRestClient {

    private static final Logger logger = LoggerFactory.getLogger(DefaultRestClient.class);
    private final SyncHttpClient syncHttpClient;
    private final AsyncHttpClient asyncHttpClient;

    DefaultRestClient(Builder builder) {
        super(builder);
        requireNonNull(authenticator, "authenticator is mandatory");
        syncHttpClient = HttpClientFactory.createSync(authenticator, httpClient, LogMode.of(logRequests, logResponses), requestLogger,
            requestLogLevel, responseLogger, responseLogLevel);
        asyncHttpClient = HttpClientFactory.createAsync(authenticator, httpClient, LogMode.of(logRequests, logResponses), requestLogger,
            requestLogLevel, responseLogger, responseLogLevel);
    }

    @Override
    public FileData upload(FileUploadRequest request) {
        Path temporaryFile = null;
        try {
            // A caller-owned stream may be non-repeatable. Snapshot it on disk for the HTTP retries.
            temporaryFile = Files.createTempFile("watsonx-upload-", ".tmp");
            try (var output = Files.newOutputStream(temporaryFile)) {
                request.inputStream().transferTo(output);
            }
            return upload(temporaryFile, request);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            if (nonNull(temporaryFile)) {
                try {
                    Files.deleteIfExists(temporaryFile);
                } catch (IOException e) {
                    logger.warn("Failed to delete temporary upload file", e);
                }
            }
        }
    }

    @Override
    FileData upload(Path path, FileUploadRequest request) {
        var multiPartRequest = MultipartBody.builder()
            .addPart("purpose", request.purpose().value())
            .addFile("file", request.fileName(), path)
            .build();

        var httpRequest = HttpRequest.newBuilder(URI.create(baseUrl + "/ml/v1/files?version=%s".formatted(version)))
            .header("Content-Type", multiPartRequest.contentType())
            .header("Accept", "application/json");

        if (nonNull(request.projectId()))
            httpRequest.header("X-IBM-Project-ID", request.projectId());

        if (nonNull(request.spaceId()))
            httpRequest.header("X-IBM-Space-ID", request.spaceId());

        if (nonNull(request.transactionId()))
            httpRequest.header(TRANSACTION_ID_HEADER, request.transactionId());

        try {
            var post = httpRequest.POST(multiPartRequest.bodyPublisher()).timeout(timeout).build();
            var httpResponse = syncHttpClient.send(post, BodyHandlers.ofString());
            return fromJson(httpResponse.body(), FileData.class);

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public FileListResponse list(FileListRequest request) {

        var url = new StringBuilder(baseUrl + "/ml/v1/files?version=%s".formatted(version));

        if (nonNull(request.after()))
            url.append("&after=").append(URLEncoder.encode(request.after(), StandardCharsets.UTF_8));

        if (nonNull(request.limit()))
            url.append("&limit=").append(request.limit());

        if (nonNull(request.order()))
            url.append("&order=").append(request.order().value());

        if (nonNull(request.purpose()))
            url.append("&purpose=").append(request.purpose().value());

        var httpRequest = HttpRequest.newBuilder(URI.create(url.toString()))
            .GET()
            .timeout(timeout)
            .header("Accept", "application/json");

        if (nonNull(request.projectId()))
            httpRequest.header("X-IBM-Project-ID", request.projectId());

        if (nonNull(request.spaceId()))
            httpRequest.header("X-IBM-Space-ID", request.spaceId());

        if (nonNull(request.transactionId()))
            httpRequest.header(TRANSACTION_ID_HEADER, request.transactionId());

        try {

            var httpResponse = syncHttpClient.send(httpRequest.build(), BodyHandlers.ofString());
            return fromJson(httpResponse.body(), FileListResponse.class);

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public String retrieve(FileRetrieveRequest request) {

        var httpRequest =
            HttpRequest.newBuilder(URI.create(baseUrl + "/ml/v1/files/%s/content?version=%s".formatted(encodePathSegment(request.fileId()), version)))
                .GET()
                .timeout(timeout)
                .header("Accept", "application/jsonl");

        if (nonNull(request.projectId()))
            httpRequest.header("X-IBM-Project-ID", request.projectId());

        if (nonNull(request.spaceId()))
            httpRequest.header("X-IBM-Space-ID", request.spaceId());

        if (nonNull(request.transactionId()))
            httpRequest.header(TRANSACTION_ID_HEADER, request.transactionId());

        try {

            var httpResponse = syncHttpClient.send(httpRequest.build(), BodyHandlers.ofString());
            return httpResponse.body();

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public FileDeleteResponse delete(FileDeleteRequest request) {

        var httpRequest =
            HttpRequest.newBuilder(URI.create(baseUrl + "/ml/v1/files/%s?version=%s".formatted(encodePathSegment(request.fileId()), version)))
                .DELETE()
                .timeout(timeout)
                .header("Accept", "application/json");

        if (nonNull(request.projectId()))
            httpRequest.header("X-IBM-Project-ID", request.projectId());

        if (nonNull(request.spaceId()))
            httpRequest.header("X-IBM-Space-ID", request.spaceId());

        if (nonNull(request.transactionId()))
            httpRequest.header(TRANSACTION_ID_HEADER, request.transactionId());

        try {

            var httpResponse = syncHttpClient.send(httpRequest.build(), BodyHandlers.ofString());
            return fromJson(httpResponse.body(), FileDeleteResponse.class);

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public CompletableFuture<FileDeleteResponse> deleteAsync(FileDeleteRequest request) {

        var httpRequest =
            HttpRequest.newBuilder(URI.create(baseUrl + "/ml/v1/files/%s?version=%s".formatted(encodePathSegment(request.fileId()), version)))
                .DELETE()
                .timeout(timeout)
                .header("Accept", "application/json");

        if (nonNull(request.projectId()))
            httpRequest.header("X-IBM-Project-ID", request.projectId());

        if (nonNull(request.spaceId()))
            httpRequest.header("X-IBM-Space-ID", request.spaceId());

        if (nonNull(request.transactionId()))
            httpRequest.header(TRANSACTION_ID_HEADER, request.transactionId());

        // The delete response is small, so parse it inline.
        var httpFuture = asyncHttpClient.send(httpRequest.build(), BodyHandlers.ofString());
        return CancellableFutures.thenApply(httpFuture, r -> Json.fromJson(r.body(), FileDeleteResponse.class));
    }

    /**
     * Returns a new {@link Builder} instance.
     */
    static Builder builder() {
        return new Builder();
    }

    /**
     * Builder class for constructing {@link DefaultRestClient} instances with configurable parameters.
     */
    public final static class Builder extends FileRestClient.Builder {

        private Builder() {}

        /**
         * Builds a {@link DefaultRestClient} instance using the configured parameters.
         *
         * @return a new instance of {@link DefaultRestClient}
         */
        public DefaultRestClient build() {
            return new DefaultRestClient(this);
        }
    }
}
