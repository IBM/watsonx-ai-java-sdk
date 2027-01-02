/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.project;

import static com.ibm.watsonx.ai.core.HttpUtils.encodePathSegment;
import static java.nio.charset.StandardCharsets.UTF_8;
import static com.ibm.watsonx.ai.core.Json.fromJson;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.Optional;
import com.ibm.watsonx.ai.core.exception.WatsonxException;
import com.ibm.watsonx.ai.core.factory.HttpClientFactory;
import com.ibm.watsonx.ai.core.http.SyncHttpClient;
import com.ibm.watsonx.ai.core.http.interceptors.LoggerInterceptor.LogMode;

/**
 * Default implementation of the {@link ProjectRestClient} abstract class.
 */
final class DefaultRestClient extends ProjectRestClient {

    private final SyncHttpClient syncHttpClient;

    DefaultRestClient(Builder builder) {
        super(builder);
        syncHttpClient = HttpClientFactory.createSync(authenticator, httpClient, LogMode.of(logRequests, logResponses), requestLogger,
            requestLogLevel, responseLogger, responseLogLevel);
    }

    @Override
    public Optional<Project> findProject(String projectId) {
        try {
            return Optional.ofNullable(getProject(projectId, null));
        } catch (WatsonxException e) {
            if (e.statusCode() == 404)
                return Optional.empty();
            throw e;
        }
    }

    @Override
    public Project getProject(String projectId, String include) {
        var url = baseUrl + "/v2/projects/" + encodePathSegment(projectId);
        if (include != null && !include.isBlank())
            url += "?include=" + URLEncoder.encode(include, UTF_8);

        try {
            var httpRequest = HttpRequest.newBuilder(URI.create(url))
                .GET()
                .header("Accept", "application/json")
                .timeout(timeout)
                .build();

            var response = syncHttpClient.send(httpRequest, BodyHandlers.ofString());
            return fromJson(response.body(), Project.class);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Returns a new {@link Builder} instance.
     */
    static Builder builder() {
        return new Builder();
    }

    /**
     * Builder class for constructing {@link DefaultRestClient} instances.
     */
    public static final class Builder extends ProjectRestClient.Builder {

        private Builder() {}

        @Override
        public DefaultRestClient build() {
            return new DefaultRestClient(this);
        }
    }
}
