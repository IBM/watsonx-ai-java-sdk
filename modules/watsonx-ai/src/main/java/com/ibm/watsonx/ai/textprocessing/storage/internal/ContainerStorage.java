/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.textprocessing.storage.internal;

import static com.ibm.watsonx.ai.core.HttpUtils.encodePathSegment;
import static java.util.Objects.nonNull;
import static java.util.Optional.ofNullable;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.Map;
import org.slf4j.event.Level;
import com.ibm.watsonx.ai.CloudRegion;
import com.ibm.watsonx.ai.core.Json;
import com.ibm.watsonx.ai.core.auth.Authenticator;
import com.ibm.watsonx.ai.core.factory.HttpClientFactory;
import com.ibm.watsonx.ai.core.http.interceptors.LoggerInterceptor.LogMode;
import com.ibm.watsonx.ai.core.http.logging.HttpRequestLogger;
import com.ibm.watsonx.ai.core.http.logging.HttpResponseLogger;
import com.ibm.watsonx.ai.core.provider.HttpClientProvider;
import com.ibm.watsonx.ai.project.Project;
import com.ibm.watsonx.ai.project.ProjectService;
import com.ibm.watsonx.ai.project.ProjectStorage;
import com.ibm.watsonx.ai.textprocessing.storage.StorageFactory;
import com.ibm.watsonx.ai.textprocessing.storage.StorageOperations;

/**
 * Resolves and caches the storage of a project or deployment space.
 */
public final class ContainerStorage {
    private final LoadingCache<Scope, StorageOperations> cache = new LoadingCache<>();
    private final ProjectService projectService;
    private final String platformUrl;
    private final String cosUrl;
    private final Authenticator authenticator;
    private final Authenticator cosAuthenticator;
    private final HttpClient httpClient;
    private final Duration timeout;
    private final boolean logRequests;
    private final boolean logResponses;
    private final HttpRequestLogger requestLogger;
    private final Level requestLogLevel;
    private final HttpResponseLogger responseLogger;
    private final Level responseLogLevel;
    private final boolean verifySsl;

    public ContainerStorage(ProjectService projectService, String baseUrl, String platformUrl, String cosUrl, Authenticator authenticator,
        Authenticator cosAuthenticator, HttpClient httpClient, Duration timeout, boolean logRequests, boolean logResponses,
        HttpRequestLogger requestLogger, Level requestLogLevel, HttpResponseLogger responseLogger, Level responseLogLevel, boolean verifySsl) {
        this.projectService = projectService;
        this.platformUrl = ofNullable(platformUrl).orElseGet(() -> CloudRegion.fromMlEndpoint(baseUrl)
            .map(CloudRegion::wxEndpoint)
            .map(url -> url.replaceFirst("/wx$", ""))
            .orElse(null));
        this.cosUrl = cosUrl;
        this.authenticator = authenticator;
        this.cosAuthenticator = cosAuthenticator;
        this.httpClient = httpClient;
        this.timeout = timeout;
        this.logRequests = logRequests;
        this.logResponses = logResponses;
        this.requestLogger = requestLogger;
        this.requestLogLevel = requestLogLevel;
        this.responseLogger = responseLogger;
        this.responseLogLevel = responseLogLevel;
        this.verifySsl = verifySsl;
    }

    public StorageOperations get(String projectId, String spaceId) {
        return cache.get(new Scope(projectId, spaceId), scope -> {
            boolean wasInterrupted = Thread.interrupted();
            try {
                return nonNull(scope.projectId()) ? forProject(scope.projectId()) : forSpace(scope.spaceId());
            } finally {
                if (wasInterrupted)
                    Thread.currentThread().interrupt();
            }
        });
    }

    private record Scope(String projectId, String spaceId) {}

    private StorageOperations forProject(String projectId) {
        var service = projectService;
        if (service == null) {
            if (platformUrl == null)
                throw new IllegalStateException("ContainerReference storage requires a ProjectService or a platform URL. "
                    + "Set projectService(ProjectService), platformUrl(String), or baseUrl(CloudRegion).");
            var builder = ProjectService.builder().baseUrl(platformUrl).authenticator(authenticator).httpClient(httpClient).timeout(timeout)
                .logRequests(logRequests).logResponses(logResponses).verifySsl(verifySsl);
            if (requestLogger != null)
                builder.logRequests(requestLogger, requestLogLevel);
            if (responseLogger != null)
                builder.logResponses(responseLogger, responseLogLevel);
            service = builder.build();
        }

        var props = service.findProject(projectId).map(Project::storage).map(ProjectStorage::properties)
            .orElseThrow(() -> new IllegalStateException("Unable to resolve COS storage for project " + projectId));
        return createStorage(props.endpointUrl(), props.bucketName());
    }

    private StorageOperations forSpace(String spaceId) {
        if (spaceId == null || platformUrl == null)
            throw new IllegalStateException("ContainerReference storage for a space requires a platform URL. "
                + "Set platformUrl(String) or baseUrl(CloudRegion), or configure a CosReference and cosUrl(String).");

        var uri = URI.create(platformUrl.replaceFirst("/$", "") + "/v2/spaces/" + encodePathSegment(spaceId) + "?include=everything");
        var request = HttpRequest.newBuilder(uri).header("Accept", "application/json").timeout(timeout).GET().build();
        var transport = ofNullable(httpClient).orElseGet(() -> HttpClientProvider.httpClient(verifySsl));
        var client = HttpClientFactory.createSync(authenticator, transport, LogMode.of(logRequests, false), requestLogger, requestLogLevel,
            null, responseLogLevel);
        try {
            var response = client.send(request, BodyHandlers.ofString());
            var details = Json.fromJson(response.body(), Map.class);
            if (details != null && details.get("entity") instanceof Map<?, ?> entity
                && entity.get("storage") instanceof Map<?, ?> storage
                && "bmcos_object_storage".equals(storage.get("type"))
                && storage.get("properties") instanceof Map<?, ?> props
                && props.get("bucket_name") instanceof String bucket) {
                var endpoint = cosUrl.isBlank() ? props.get("endpoint_url") : cosUrl;
                if (endpoint instanceof String url)
                    return createStorage(url, bucket);
            }
            throw new IllegalStateException("Unable to resolve IBM Cloud Object Storage for space " + spaceId
                + ". Configure a CosReference for explicit COS access.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private StorageOperations createStorage(String url, String bucket) {
        if (url == null || url.isBlank() || bucket == null || bucket.isBlank())
            throw new IllegalStateException("Container storage metadata must supply the COS endpoint and bucket name.");
        return StorageFactory.cos(url.replaceFirst("/$", ""), bucket, authenticator, cosAuthenticator, httpClient, timeout,
            logRequests, logResponses, requestLogger, requestLogLevel, responseLogger, responseLogLevel, verifySsl);
    }
}
