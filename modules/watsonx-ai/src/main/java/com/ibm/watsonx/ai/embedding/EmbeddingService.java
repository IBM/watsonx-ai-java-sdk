/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.embedding;

import static java.util.Objects.isNull;
import static java.util.Objects.nonNull;
import static java.util.Objects.requireNonNull;
import static java.util.Objects.requireNonNullElse;
import static java.util.concurrent.CompletableFuture.allOf;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import com.ibm.watsonx.ai.Crypto;
import com.ibm.watsonx.ai.WatsonxService.ModelService;
import com.ibm.watsonx.ai.core.auth.Authenticator;
import com.ibm.watsonx.ai.core.exception.JsonException;

/**
 * Service class to interact with IBM watsonx.ai Text Embeddings APIs.
 * <p>
 * <b>Example usage:</b>
 *
 * <pre>{@code
 * EmbeddingService embeddingService = EmbeddingService.builder()
 *     .baseUrl("https://...")  // or use CloudRegion
 *     .apiKey("my-api-key")    // creates an IBM Cloud Authenticator
 *     .projectId("project-id")
 *     .modelId("ibm/granite-embedding-278m-multilingual")
 *     .build();
 *
 * EmbeddingResponse response = embeddingService.embed(
 *     "First input",
 *     "Second input"
 * );
 * }</pre>
 *
 * To use a custom authentication mechanism, configure it explicitly with {@code authenticator(Authenticator)}.
 *
 * @see Authenticator
 */
public class EmbeddingService extends ModelService {
    private static final int MAX_BATCH_SIZE = 1000;
    private static final int MAX_CONCURRENCY = 10;
    private final EmbeddingRestClient client;
    private final int batchSize;
    private final int concurrencyLimit;

    private EmbeddingService(Builder builder) {
        super(builder);
        requireNonNull(builder.authenticator(), "authenticator cannot be null");
        batchSize = builder.batchSize;
        concurrencyLimit = builder.concurrencyLimit;
        client = EmbeddingRestClient.builder()
            .baseUrl(baseUrl)
            .version(version)
            .logRequests(logRequests)
            .logResponses(logResponses)
            .requestLogger(requestLogger, requestLogLevel)
            .responseLogger(responseLogger, responseLogLevel)
            .timeout(timeout)
            .authenticator(builder.authenticator())
            .httpClient(httpClient)
            .verifySsl(verifySsl)
            .build();
    }

    /**
     * Embeds the provided strings into a vector space and returns the embedding results.
     *
     * @param inputs The strings to be embedded.
     * @return An EmbeddingResponse object containing the embedding results.
     */
    public EmbeddingResponse embed(String... inputs) {
        return embed(Arrays.asList(inputs));
    }

    /**
     * Embeds the provided strings into a vector space and returns the embedding results.
     *
     * @param inputs The strings to be embedded.
     * @return An EmbeddingResponse object containing the embedding results.
     */
    public EmbeddingResponse embed(List<String> inputs) {
        return embed(inputs, null);
    }

    /**
     * Embeds the provided strings into a vector space and returns the embedding results.
     *
     * @param inputs The strings to be embedded.
     * @param parameters Parameters for the embedding request.
     * @return An EmbeddingResponse object containing the embedding results.
     */
    public EmbeddingResponse embed(List<String> inputs, EmbeddingParameters parameters) {
        return embed(
            EmbeddingRequest.builder()
                .inputs(inputs)
                .parameters(parameters)
                .build()
        );
    }

    /**
     * Embeds the provided request into a vector space and returns the embedding results.
     *
     * @param request The request to be embedded.
     * @return An EmbeddingResponse object containing the embedding results.
     */
    public EmbeddingResponse embed(EmbeddingRequest request) {

        requireNonNull(request, "Request cannot be null");
        requireNonNull(request.inputs(), "Inputs cannot be null");

        EmbeddingParameters parameters = request.parameters();
        List<String> inputs = request.inputs();
        ProjectSpace projectSpace = resolveProjectSpace(parameters);
        final String projectId = projectSpace.projectId();
        final String spaceId = projectSpace.spaceId();
        final String modelId = nonNull(parameters) ? requireNonNullElse(parameters.modelId(), this.modelId) : this.modelId;
        final Crypto crypto = nonNull(parameters) && nonNull(parameters.crypto()) ? new Crypto(parameters.crypto()) : null;
        final String transactionId = nonNull(parameters) ? parameters.transactionId() : null;
        final EmbeddingRequestParameters requestParameters = nonNull(parameters) ? parameters.toEmbeddingRequestParameters() : null;

        if (inputs.size() <= batchSize) {
            var embeddingRequest = new EmbeddingPayload(modelId, spaceId, projectId, inputs, requestParameters, crypto);
            return client.embedding(transactionId, embeddingRequest);
        }

        EmbeddingResponse first = null;
        int inputTokenCount = 0;
        boolean completeUsage = true;
        List<EmbeddingResponse.Result> results = new ArrayList<>();
        int nextInput = 0;
        while (nextInput < inputs.size()) {
            var futures = new ArrayList<CompletableFuture<EmbeddingResponse>>(concurrencyLimit);
            while (nextInput < inputs.size() && futures.size() < concurrencyLimit) {
                int end = nextInput + Math.min(batchSize, inputs.size() - nextInput);
                var payload = new EmbeddingPayload(modelId, spaceId, projectId, inputs.subList(nextInput, end), requestParameters, crypto);
                futures.add(client.embeddingAsync(transactionId, payload));
                nextInput = end;
            }
            allOf(futures.toArray(CompletableFuture<?>[]::new)).join();

            if (first == null)
                first = futures.get(0).join();
            for (var future : futures) {
                var response = future.join();
                var batchResults = response.results();
                int offset = results.size();
                int expected = Math.min(batchSize, inputs.size() - offset);
                int received = isNull(batchResults) ? 0 : batchResults.size();
                if (received != expected)
                    throw new JsonException("Expected %d embeddings for the batch at input index %d, but received %d"
                        .formatted(expected, offset, received));
                results.addAll(batchResults);
                if (nonNull(response.inputTokenCount()))
                    inputTokenCount += response.inputTokenCount();
                else
                    completeUsage = false;
            }
        }

        return new EmbeddingResponse(requireNonNullElse(first.modelId(), modelId), first.createdAt(), results,
            completeUsage ? inputTokenCount : null);
    }

    /**
     * Returns a new {@link Builder} instance.
     * <p>
     * <b>Example usage:</b>
     *
     * <pre>{@code
     * EmbeddingService embeddingService = EmbeddingService.builder()
     *     .baseUrl("https://...")  // or use CloudRegion
     *     .apiKey("my-api-key")    // creates an IBM Cloud Authenticator
     *     .projectId("project-id")
     *     .modelId("ibm/granite-embedding-278m-multilingual")
     *     .build();
     *
     * EmbeddingResponse response = embeddingService.embed(
     *     "First input",
     *     "Second input"
     * );
     * }</pre>
     *
     * @return {@link Builder} instance.
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Builder class for constructing {@link EmbeddingService} instances with configurable parameters.
     */
    public final static class Builder extends ModelService.Builder<Builder> {

        private int batchSize = MAX_BATCH_SIZE;
        private int concurrencyLimit = 5;

        private Builder() {}

        /**
         * Sets the maximum inputs sent in one embedding request. Defaults to 1000.
         *
         * @param batchSize number of inputs per request, from 1 to 1000
         * @return this builder
         */
        public Builder batchSize(int batchSize) {
            if (batchSize < 1 || batchSize > MAX_BATCH_SIZE)
                throw new IllegalArgumentException("batchSize must be between 1 and " + MAX_BATCH_SIZE);
            this.batchSize = batchSize;
            return this;
        }

        /**
         * Sets the maximum number of simultaneous requests for one embedding operation. Defaults to 5.
         *
         * @param concurrencyLimit number of concurrent requests, from 1 to 10
         * @return this builder
         */
        public Builder concurrencyLimit(int concurrencyLimit) {
            if (concurrencyLimit < 1 || concurrencyLimit > MAX_CONCURRENCY)
                throw new IllegalArgumentException("concurrencyLimit must be between 1 and " + MAX_CONCURRENCY);
            this.concurrencyLimit = concurrencyLimit;
            return this;
        }

        /**
         * Builds a {@link EmbeddingService} instance using the configured parameters.
         *
         * @return a new instance of {@link EmbeddingService}
         */
        public EmbeddingService build() {
            return new EmbeddingService(this);
        }
    }
}
