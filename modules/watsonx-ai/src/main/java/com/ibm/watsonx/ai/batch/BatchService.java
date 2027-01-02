/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.batch;

import static java.util.Objects.isNull;
import static java.util.Objects.nonNull;
import static java.util.Objects.requireNonNull;
import static java.util.Objects.requireNonNullElse;
import static java.util.Objects.requireNonNullElseGet;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.StringJoiner;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.ibm.watsonx.ai.WatsonxService.ScopedService;
import com.ibm.watsonx.ai.chat.ChatRequest;
import com.ibm.watsonx.ai.chat.ChatResponse;
import com.ibm.watsonx.ai.chat.internal.ChatUtility;
import com.ibm.watsonx.ai.core.Json;
import com.ibm.watsonx.ai.core.internal.Polling;
import com.ibm.watsonx.ai.core.auth.Authenticator;
import com.ibm.watsonx.ai.core.exception.WatsonxException;
import com.ibm.watsonx.ai.core.spi.json.TypeToken;
import com.ibm.watsonx.ai.file.FileDeleteRequest;
import com.ibm.watsonx.ai.file.FileRetrieveRequest;
import com.ibm.watsonx.ai.file.FileService;
import com.ibm.watsonx.ai.file.FileUploadRequest;
import com.ibm.watsonx.ai.file.Purpose;

/**
 * Service for interacting with IBM watsonx.ai Batches API.
 * <p>
 * <b>Example usage:</b>
 *
 * <pre>{@code
 * BatchService batchService = BatchService.builder()
 *     .baseUrl("https://...")  // or use CloudRegion
 *     .apiKey("my-api-key")    // creates an IBM Cloud Authenticator
 *     .projectId("project-id")
 *     .endpoint("/v1/chat/completions")
 *     .fileService(fileService)
 *     .build();
 *
 * BatchData batchData = batchService.submit(Path.of("mydata.jsonl"));
 * }</pre>
 *
 * To use a custom authentication mechanism, configure it explicitly with {@code authenticator(Authenticator)}.
 *
 * @see Authenticator
 * @see FileService
 */
public class BatchService extends ScopedService {
    private static final Logger logger = LoggerFactory.getLogger(BatchService.class);
    private final BatchRestClient client;
    private final FileService fileService;
    private final Boolean removeUploadedFile;
    private final boolean removeOutputFile;
    private final String endpoint;

    private BatchService(Builder builder) {
        super(builder);
        requireNonNull(builder.authenticator(), "authenticator cannot be null");
        fileService = requireNonNull(builder.fileService, "file service cannot be null");
        endpoint = requireNonNull(builder.endpoint, "the default endpoint cannot be null");
        removeOutputFile = requireNonNullElse(builder.removeOutputFile, true);
        removeUploadedFile = builder.removeUploadedFile;
        client = BatchRestClient.builder()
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
     * Submits a batch job using the file at the given {@link Path}.
     *
     * @param path the path to the JSONL file to upload and submit
     * @return a {@link BatchData} object containing the metadata of the submitted batch job
     */
    public BatchData submit(Path path) {
        return submit(path, null);
    }

    /**
     * Submits a batch job using the file at the given {@link Path} and waits for completion, then returns the results deserialized as a list of
     * {@link BatchResult}.
     *
     * @param <T> the type of the response body in each batch result
     * @param path the path to the JSONL file to upload and submit
     * @param clazz the class to deserialize each result's response body into
     * @return a list of {@link BatchResult} containing the deserialized responses
     */
    public <T> List<BatchResult<T>> submitAndFetch(Path path, Class<T> clazz) {
        return submitAndFetch(path, null, clazz);
    }

    /**
     * Submits a batch job using the file at the given {@link Path} with additional parameters.
     *
     * @param path the path to the JSONL file to upload and submit
     * @param parameters optional {@link BatchCreateRequest} providing additional parameters
     * @return a {@link BatchData} object containing the metadata of the submitted batch job
     */
    public BatchData submit(Path path, BatchCreateRequest parameters) {
        requireNonNull(path, "path cannot be null");
        return submit(path.toFile(), parameters);
    }

    /**
     * Submits a batch job using the file at the given {@link Path} with additional parameters, waits for completion, then returns the results
     * deserialized as a list of {@link BatchResult}.
     *
     * @param <T> the type of the response body in each batch result
     * @param path the path to the JSONL file to upload and submit
     * @param parameters optional {@link BatchCreateRequest} providing additional parameters
     * @param clazz the class to deserialize each result's response body into
     * @return a list of {@link BatchResult} containing the deserialized responses
     */
    public <T> List<BatchResult<T>> submitAndFetch(Path path, BatchCreateRequest parameters, Class<T> clazz) {
        requireNonNull(path, "path cannot be null");
        return submitAndFetch(path.toFile(), parameters, clazz);
    }

    /**
     * Submits a batch job using the given {@link File}.
     *
     * @param file the JSONL file to upload and submit
     * @return a {@link BatchData} object containing the metadata of the submitted batch job
     */
    public BatchData submit(File file) {
        return submit(file, null);
    }

    /**
     * Submits a batch job using the given {@link File} and waits for completion, then returns the results deserialized as a list of
     * {@link BatchResult}.
     *
     * @param <T> the type of the response body in each batch result
     * @param file the JSONL file to upload and submit
     * @param clazz the class to deserialize each result's response body into
     * @return a list of {@link BatchResult} containing the deserialized responses
     */
    public <T> List<BatchResult<T>> submitAndFetch(File file, Class<T> clazz) {
        return submitAndFetch(file, null, clazz);
    }

    /**
     * Submits a batch job using the given {@link File} with additional parameters.
     *
     * @param file the JSONL file to upload and submit
     * @param parameters optional {@link BatchCreateRequest} providing additional parameters
     * @return a {@link BatchData} object containing the metadata of the submitted batch job
     */
    public BatchData submit(File file, BatchCreateRequest parameters) {
        requireNonNull(file, "file cannot be null");
        try (var is = new FileInputStream(file)) {
            return submit(is, file.getName(), parameters);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Submits a batch job using the given {@link File} with additional parameters, waits for completion, then returns the results deserialized as a
     * list of {@link BatchResult}.
     *
     * @param <T> the type of the response body in each batch result
     * @param file the JSONL file to upload and submit
     * @param parameters optional {@link BatchCreateRequest} providing additional parameters
     * @param clazz the class to deserialize each result's response body into
     * @return a list of {@link BatchResult} containing the deserialized responses
     */
    public <T> List<BatchResult<T>> submitAndFetch(File file, BatchCreateRequest parameters, Class<T> clazz) {
        requireNonNull(file, "file cannot be null");
        try (var is = new FileInputStream(file)) {
            return submitAndFetch(is, file.getName(), parameters, clazz);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Submits a batch job using the given {@link InputStream}.
     *
     * @param inputStream the input stream of the JSONL file content to upload and submit
     * @return a {@link BatchData} object containing the metadata of the submitted batch job
     */
    public BatchData submit(InputStream inputStream) {
        return submit(inputStream, UUID.randomUUID().toString());
    }

    /**
     * Submits a batch job using the given {@link InputStream} and file name.
     *
     * @param inputStream the input stream of the JSONL file content to upload and submit
     * @param fileName the name of the file
     * @return a {@link BatchData} object containing the metadata of the submitted batch job
     */
    public BatchData submit(InputStream inputStream, String fileName) {
        return submit(inputStream, fileName, null);
    }

    /**
     * Submits a batch job using the given {@link InputStream}, waits for completion, then returns the results deserialized as a list of
     * {@link BatchResult}.
     *
     * @param <T> the type of the response body in each batch result
     * @param inputStream the input stream of the JSONL file content to upload and submit
     * @param clazz the class to deserialize each result's response body into
     * @return a list of {@link BatchResult} containing the deserialized responses
     */
    public <T> List<BatchResult<T>> submitAndFetch(InputStream inputStream, Class<T> clazz) {
        return submitAndFetch(inputStream, UUID.randomUUID().toString(), clazz);
    }

    /**
     * Submits a batch job using the given {@link InputStream} and file name, waits for completion, then returns the results deserialized as a list of
     * {@link BatchResult}.
     *
     * @param <T> the type of the response body in each batch result
     * @param inputStream the input stream of the JSONL file content to upload and submit
     * @param fileName the name of the file
     * @param clazz the class to deserialize each result's response body into
     * @return a list of {@link BatchResult} containing the deserialized responses
     */
    public <T> List<BatchResult<T>> submitAndFetch(InputStream inputStream, String fileName, Class<T> clazz) {
        return submitAndFetch(inputStream, fileName, null, clazz);
    }

    /**
     * Submits a batch job using the given {@link InputStream}, file name, and additional parameters.
     *
     * @param inputStream the input stream of the JSONL file content to upload and submit
     * @param fileName the name of the file
     * @param parameters optional {@link BatchCreateRequest} providing additional parameters
     * @return a {@link BatchData} object containing the metadata of the submitted batch job
     */
    public BatchData submit(InputStream inputStream, String fileName, BatchCreateRequest parameters) {
        return submit(prepareRequest(inputStream, fileName, parameters, false));
    }

    /**
     * Submits a batch job using the given {@link InputStream}, file name, and additional parameters, waits for completion, then returns the results
     * deserialized as a list of {@link BatchResult}.
     *
     * @param <T> the type of the response body in each batch result
     * @param inputStream the input stream of the JSONL file content to upload and submit
     * @param fileName the name of the file
     * @param parameters optional {@link BatchCreateRequest} providing additional parameters
     * @param clazz the class to deserialize each result's response body into
     * @return a list of {@link BatchResult} containing the deserialized responses
     */
    public <T> List<BatchResult<T>> submitAndFetch(InputStream inputStream, String fileName, BatchCreateRequest parameters, Class<T> clazz) {
        return submitAndFetch(inputStream, fileName, parameters, clazz, true).results();
    }

    /**
     * Submits a batch job using the provided {@link BatchCreateRequest}, waits for completion, then returns the results deserialized as a list of
     * {@link BatchResult}.
     *
     * @param <T> the type of the response body in each batch result
     * @param request the {@link BatchCreateRequest} describing the batch job
     * @param clazz the class to deserialize each result's response body into
     * @return a list of {@link BatchResult} containing the deserialized responses
     */
    public <T> List<BatchResult<T>> submitAndFetch(BatchCreateRequest request, Class<T> clazz) {
        return submitAndFetch(request, clazz, false, true, UnaryOperator.identity()).results();
    }

    /**
     * Waits for the batch to finish and returns the final job details and available results. The job details include the batch ID, request counts and
     * the error file ID when the service produces one. The preexisting input file is retained by default.
     *
     * @param <T> the type of the response body in each batch result
     * @param request the batch request with the existing input file ID
     * @param clazz the class to deserialize each result's response body into
     * @return the terminal batch details and any available results
     */
    public <T> BatchOutput<T> submitAndFetchWithDetails(BatchCreateRequest request, Class<T> clazz) {
        return submitAndFetch(request, clazz, false, false, UnaryOperator.identity());
    }

    /**
     * Uploads a file, waits for the batch to finish and returns the final job details and available results.
     *
     * @param <T> the type of the response body in each batch result
     * @param path the JSONL file to upload and submit
     * @param parameters optional {@link BatchCreateRequest} with additional parameters
     * @param clazz the class to deserialize each result's response body into
     * @return the terminal batch details and any available results
     */
    public <T> BatchOutput<T> submitAndFetchWithDetails(Path path, BatchCreateRequest parameters, Class<T> clazz) {
        requireNonNull(path, "path cannot be null");
        try (var input = new FileInputStream(path.toFile())) {
            return submitAndFetchWithDetails(input, path.getFileName().toString(), parameters, clazz);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Uploads the input, waits for the batch to finish and returns the final job details and available results.
     *
     * @param <T> the type of the response body in each batch result
     * @param inputStream the JSONL content to upload and submit, owned by the caller
     * @param fileName the name of the file to upload
     * @param parameters optional {@link BatchCreateRequest} with additional parameters
     * @param clazz the class to deserialize each result's response body into
     * @return the terminal batch details and any available results
     */
    public <T> BatchOutput<T> submitAndFetchWithDetails(InputStream inputStream, String fileName, BatchCreateRequest parameters, Class<T> clazz) {
        return submitAndFetch(inputStream, fileName, parameters, clazz, false);
    }

    /**
     * Submits a batch of chat requests, waits for completion, and returns the results.
     * <p>
     * The returned results maintain input order. The SDK assigns each request a numeric {@code custom_id} equal to its zero-based input position.
     *
     * @param requests the list of {@link ChatRequest} objects to process in batch
     * @return a list of {@link BatchResult} containing the {@link ChatResponse} for each request
     */
    public List<BatchResult<ChatResponse>> submitChatRequestsAndFetch(List<ChatRequest> requests) {
        return submitChatRequestsAndFetch(requests, true).results();
    }

    /**
     * Submits chat requests as a batch and returns the final job details and any available results in input order. The SDK assigns each request a
     * numeric {@code custom_id} equal to its zero-based input position.
     *
     * @param requests the chat requests to process
     * @return the terminal batch details and any available chat results
     */
    public BatchOutput<ChatResponse> submitChatRequestsAndFetchWithDetails(List<ChatRequest> requests) {
        return submitChatRequestsAndFetch(requests, false);
    }

    /**
     * Submits a batch job using the provided {@link BatchCreateRequest}.
     *
     * @param request the {@link BatchCreateRequest} describing the batch job
     * @return a {@link BatchData} object containing the metadata of the submitted batch job
     */
    public BatchData submit(BatchCreateRequest request) {
        return submit(request, null);
    }

    /**
     * Retrieves the details of a batch job by its identifier.
     *
     * @param batchId the unique identifier of the batch job to retrieve
     * @return a {@link BatchData} object containing the current metadata of the batch job
     */
    public BatchData retrieve(String batchId) {
        return retrieve(BatchRetrieveRequest.builder().batchId(batchId).build());
    }

    /**
     * Retrieves the details of a batch job by its identifier.
     *
     * @param request the {@link BatchRetrieveRequest} containing the batch job identifier
     * @return a {@link BatchData} object containing the current metadata of the batch job
     */
    public BatchData retrieve(BatchRetrieveRequest request) {
        requireNonNull(request, "request cannot be null");
        requireNonNull(request.batchId(), "request.batchId cannot be null");

        var projectSpace = resolveProjectSpace(request);

        return client.retrieve(
            BatchRetrieveRequest.builder()
                .projectId(projectSpace.projectId())
                .spaceId(projectSpace.spaceId())
                .batchId(request.batchId())
                .transactionId(request.transactionId())
                .build());
    }

    /**
     * Lists all batch jobs.
     *
     * @return a {@link BatchListResponse} containing the list of batch jobs
     */
    public BatchListResponse list() {
        return list(BatchListRequest.builder().build());
    }

    /**
     * Lists batch jobs according to the provided {@link BatchListRequest}.
     *
     * @param request the {@link BatchListRequest} containing optional filtering and pagination parameters
     * @return a {@link BatchListResponse} containing the list of batch jobs
     */
    public BatchListResponse list(BatchListRequest request) {
        requireNonNull(request, "request cannot be null");
        var projectSpace = resolveProjectSpace(request);
        return client.list(
            BatchListRequest.builder()
                .limit(request.limit())
                .projectId(projectSpace.projectId())
                .spaceId(projectSpace.spaceId())
                .transactionId(request.transactionId())
                .build());
    }

    /**
     * Cancels a batch job by its identifier.
     *
     * @param batchId the unique identifier of the batch job to cancel
     * @return a {@link BatchData} object containing the updated metadata of the cancelled batch job
     */
    public BatchData cancel(String batchId) {
        return cancel(BatchCancelRequest.builder().batchId(batchId).build());
    }

    /**
     * Cancels a batch job using the provided {@link BatchCancelRequest}.
     *
     * @param request the {@link BatchCancelRequest} containing the batch job identifier and optional parameters
     * @return a {@link BatchData} object containing the updated metadata of the cancelled batch job
     */
    public BatchData cancel(BatchCancelRequest request) {
        requireNonNull(request, "request cannot be null");
        requireNonNull(request.batchId(), "request.batchId cannot be null");

        var projectSpace = resolveProjectSpace(request);

        return client.cancel(
            BatchCancelRequest.builder()
                .projectId(projectSpace.projectId())
                .spaceId(projectSpace.spaceId())
                .batchId(request.batchId())
                .transactionId(request.transactionId())
                .build());
    }

    /**
     * Returns a new {@link Builder} instance.
     * <p>
     * <b>Example usage:</b>
     *
     * <pre>{@code
     * BatchService batchService = BatchService.builder()
     *     .baseUrl("https://...")  // or use CloudRegion
     *     .apiKey("my-api-key")    // creates an IBM Cloud Authenticator
     *     .projectId("project-id")
     *     .endpoint("/v1/chat/completions")
     *     .fileService(fileService)
     *     .build();
     * }</pre>
     *
     * @return a new {@link Builder} instance
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Builder class for constructing {@link BatchService} instances with configurable parameters.
     */
    public final static class Builder extends ScopedService.Builder<Builder> {
        private FileService fileService;
        private String endpoint;
        private Boolean removeUploadedFile;
        private Boolean removeOutputFile;

        private Builder() {}

        /**
         * Sets the {@link FileService} used to upload files and retrieve batch output.
         * <p>
         * Required when submitting jobs via file upload (i.e., using {@link Path}, {@link File}, or {@link InputStream} overloads) or when using
         * {@code submitAndFetch}.
         *
         * @param fileService the {@link FileService} instance to use
         * @return this builder
         */
        public Builder fileService(FileService fileService) {
            this.fileService = fileService;
            return this;
        }

        /**
         * Sets the default endpoint for batch inference requests (e.g., {@code /v1/chat/completions}).
         * <p>
         * This value is used when the submitted {@link BatchCreateRequest} does not specify an endpoint.
         *
         * @param endpoint the default endpoint path
         * @return this builder
         */
        public Builder endpoint(String endpoint) {
            this.endpoint = endpoint;
            return this;
        }

        /**
         * Sets whether the input file should be automatically deleted after the batch job completes. By default, files uploaded by this service
         * during submission are removed and files submitted by ID are retained.
         *
         * @param removeUploadedFile {@code true} to delete the input file after completion
         * @return this builder
         */
        public Builder removeUploadedFile(Boolean removeUploadedFile) {
            this.removeUploadedFile = removeUploadedFile;
            return this;
        }

        /**
         * Sets whether the output file should be automatically deleted after the batch job completes.
         *
         * @param removeOutputFile {@code true} to delete the output file after completion
         * @return this builder
         */
        public Builder removeOutputFile(Boolean removeOutputFile) {
            this.removeOutputFile = removeOutputFile;
            return this;
        }

        /**
         * Builds a {@link BatchService} instance using the configured parameters.
         *
         * @return a new instance of {@link BatchService}
         */
        public BatchService build() {
            return new BatchService(this);
        }
    }

    private <T> BatchOutput<T> submitAndFetch(InputStream inputStream, String fileName, BatchCreateRequest parameters, Class<T> clazz,
        boolean requireCompleted) {
        requireNonNull(clazz, "clazz cannot be null");
        return submitAndFetch(prepareRequest(inputStream, fileName, parameters, true), clazz, true, requireCompleted, UnaryOperator.identity());
    }

    private <T> BatchOutput<T> submitAndFetch(BatchCreateRequest request, Class<T> clazz, boolean uploadedInput, boolean requireCompleted,
        UnaryOperator<List<BatchResult<T>>> processResults) {
        requireNonNull(request, "request cannot be null");
        requireNonNull(clazz, "clazz cannot be null");

        var projectSpace = resolveProjectSpace(request);
        var removeUploadedFile = requireNonNullElse(request.removeUploadedFile(), requireNonNullElse(this.removeUploadedFile, uploadedInput));
        var removeOutputFile = nonNull(request.removeOutputFile()) ? request.removeOutputFile() : this.removeOutputFile;
        var submission = new BatchSubmission();
        BatchData batchData;
        try {
            batchData = submit(
                BatchCreateRequest.builder(request)
                    .removeUploadedFile(false)
                    .removeOutputFile(false)
                    .build(),
                submission);
        } catch (WatsonxException e) {
            if (uploadedInput && removeUploadedFile && submission.wasRejected(e))
                deleteFileQuietly(request.inputFileId(), request.transactionId(), projectSpace);
            throw e;
        }

        // A previous attempt may have created another job using the same input file.
        removeUploadedFile = removeUploadedFile && !submission.hasUncertainAttempt();
        var timeout = requireNonNullElse(request.timeout(), this.timeout);
        var polling = Polling.start(timeout, () -> batchTimeout(request.inputFileId(), timeout));
        var status = batchData.status();

        try {
            while (isInProgress(status)) {
                var requestTimeout = polling.awaitNext();

                try {
                    batchData = requireNonNull(client.retrieve(
                        BatchRetrieveRequest.builder()
                            .batchId(batchData.id())
                            .projectId(projectSpace.projectId())
                            .spaceId(projectSpace.spaceId())
                            .transactionId(request.transactionId())
                            .build(),
                        requestTimeout), "The batch details response cannot be null");
                } catch (RuntimeException e) {
                    throw polling.translateFailure(e);
                }

                polling.checkDeadline();

                status = batchData.status();
            }
        } catch (InterruptedException e) {
            try {
                cleanUpAfterAbortedBatch(batchData, removeUploadedFile, removeOutputFile, projectSpace, request.transactionId());
            } finally {
                Thread.currentThread().interrupt();
            }
            throw new RuntimeException("Batch execution interrupted", e);
        } catch (RuntimeException e) {
            cleanUpAfterAbortedBatch(batchData, removeUploadedFile, removeOutputFile, projectSpace, request.transactionId());
            throw e;
        }

        boolean completed = Status.COMPLETED.value().equalsIgnoreCase(status);
        if (!completed && !isTerminalFailure(status))
            throw unsuccessfulBatch(batchData);

        var inputFileId = requireNonNullElse(batchData.inputFileId(), request.inputFileId());
        var outputFileId = batchData.outputFileId();
        if (completed && requireCompleted)
            requireNonNull(outputFileId, "The completed batch %s did not provide an output file ID".formatted(batchData.id()));
        List<BatchResult<T>> results = List.of();
        if ((completed || !requireCompleted) && nonNull(outputFileId)) {
            var output = fileService.retrieve(FileRetrieveRequest.builder()
                .fileId(outputFileId)
                .projectId(projectSpace.projectId())
                .spaceId(projectSpace.spaceId())
                .transactionId(request.transactionId())
                .build());
            TypeToken<BatchResult<T>> resultType = TypeToken.parameterizedOf(BatchResult.class, clazz);
            results = output.lines()
                .filter(line -> !line.isBlank())
                .map(line -> Json.fromJson(line, resultType))
                .toList();
        }
        var output = new BatchOutput<>(batchData, processResults.apply(results));
        deleteFile(removeUploadedFile ? inputFileId : null, removeOutputFile ? outputFileId : null, request.transactionId(), projectSpace);
        if (!completed && requireCompleted)
            throw unsuccessfulBatch(batchData);
        return output;
    }

    private static RuntimeException unsuccessfulBatch(BatchData batch) {
        return new RuntimeException("The batch operation did not complete successfully (status: %s): %s".formatted(batch.status(), batch));
    }

    private RuntimeException batchTimeout(String inputFileId, Duration timeout) {
        return new RuntimeException(
            "The execution of the batch operation for the file \"%s\" took longer than the timeout set by %s milliseconds"
                .formatted(inputFileId, timeout.toMillis()));
    }

    private void cleanUpAfterAbortedBatch(BatchData batchData, boolean removeUploadedFile, boolean removeOutputFile, ProjectSpace projectSpace,
        String transactionId) {
        if (Status.COMPLETED.value().equalsIgnoreCase(batchData.status()))
            return;

        boolean wasInterrupted = Thread.interrupted();
        try {
            var lastResponse = batchData;
            if (!isTerminalFailure(batchData.status()))
                lastResponse = cancel(BatchCancelRequest.builder()
                    .batchId(batchData.id())
                    .projectId(projectSpace.projectId())
                    .spaceId(projectSpace.spaceId())
                    .transactionId(transactionId)
                    .build());
            if (isNull(lastResponse) || !isTerminalFailure(lastResponse.status()))
                return;

            var inputFileId = nonNull(lastResponse.inputFileId()) ? lastResponse.inputFileId() : batchData.inputFileId();
            var outputFileId = nonNull(lastResponse.outputFileId()) ? lastResponse.outputFileId() : batchData.outputFileId();
            deleteFile(removeUploadedFile ? inputFileId : null, removeOutputFile ? outputFileId : null, transactionId, projectSpace);
        } catch (Exception e) {
            logger.warn("Failed to cancel batch job {}", batchData.id(), e);
        } finally {
            if (wasInterrupted)
                Thread.currentThread().interrupt();
        }
    }

    /**
     * Returns true while the batch job is in a known, non-terminal state.
     */
    private static boolean isInProgress(String status) {
        return Status.VALIDATING.value().equalsIgnoreCase(status)
            || Status.IN_PROGRESS.value().equalsIgnoreCase(status)
            || Status.FINALIZING.value().equalsIgnoreCase(status)
            || "cancelling".equalsIgnoreCase(status);
    }

    private static boolean isTerminalFailure(String status) {
        return Status.FAILED.value().equalsIgnoreCase(status)
            || "cancelled".equalsIgnoreCase(status)
            || "expired".equalsIgnoreCase(status);
    }

    private BatchOutput<ChatResponse> submitChatRequestsAndFetch(List<ChatRequest> requests, boolean requireCompleted) {
        // Create the JSONL strings
        var jsonl = new StringJoiner("\n");
        int requestCount = requests.size();
        for (var i = 0; i < requestCount; i++) {
            var request = requests.get(i);
            requireNonNull(request.parameters(), "The modelId parameter is mandatory");
            requireNonNull(request.parameters().modelId(), "The modelId parameter is mandatory");
            var json = Json.toJson(ChatUtility.buildTextChatRequest(request, null));
            jsonl.add("{\"custom_id\": \"%s\", \"method\": \"POST\", \"url\":\"/v1/chat/completions\", \"body\":%s}".formatted(i, json));
        }
        jsonl.add("");

        var parameters = BatchCreateRequest.builder()
            .endpoint("/v1/chat/completions")
            .build();

        try (var inputStream = new ByteArrayInputStream(jsonl.toString().getBytes(StandardCharsets.UTF_8))) {
            var request = prepareRequest(inputStream, UUID.randomUUID().toString(), parameters, true);
            return submitAndFetch(request, ChatResponse.class, true, requireCompleted, results -> orderChatResults(results, requestCount));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static List<BatchResult<ChatResponse>> orderChatResults(List<BatchResult<ChatResponse>> results, int requestCount) {
        var ordered = new TreeMap<Integer, BatchResult<ChatResponse>>();
        for (var result : results) {
            String id = isNull(result) ? null : result.customId();
            int index;
            try {
                index = Integer.parseInt(id);
            } catch (NumberFormatException e) {
                throw new IllegalStateException("Invalid custom_id in batch chat output: " + id, e);
            }
            if (index < 0 || index >= requestCount || nonNull(ordered.putIfAbsent(index, result)))
                throw new IllegalStateException("Out-of-range or duplicate custom_id in batch chat output: " + id);
        }
        return List.copyOf(ordered.values());
    }

    private BatchData submit(BatchCreateRequest request, BatchSubmission submission) {
        requireNonNull(request, "request cannot be null");
        requireNonNull(request.inputFileId(), "request.inputFileId cannot be null");

        var projectSpace = resolveProjectSpace(request);
        var endpoint = nonNull(request.endpoint()) ? request.endpoint() : this.endpoint;
        validateAsyncCleanup(request);

        return client.submit(
            BatchCreateRequest.builder(request)
                .projectId(projectSpace.projectId())
                .spaceId(projectSpace.spaceId())
                .endpoint(endpoint)
                .build(),
            submission);
    }

    /**
     * Deletes the input and/or output files associated with a completed batch job.
     *
     * @param inputFileId the identifier of the input file to delete, or {@code null} to skip
     * @param outputFileId the identifier of the output file to delete, or {@code null} to skip
     * @param transactionId optional transaction identifier to propagate to the delete requests
     * @param projectSpace the project or space resolved for the batch job
     */
    private void deleteFile(String inputFileId, String outputFileId, String transactionId, ProjectSpace projectSpace) {
        deleteFileQuietly(inputFileId, transactionId, projectSpace);
        deleteFileQuietly(outputFileId, transactionId, projectSpace);
    }

    private void deleteFileQuietly(String fileId, String transactionId, ProjectSpace projectSpace) {
        if (isNull(fileId))
            return;
        try {
            fileService.deleteAsync(FileDeleteRequest.builder()
                .fileId(fileId)
                .projectId(projectSpace.projectId())
                .spaceId(projectSpace.spaceId())
                .transactionId(transactionId)
                .build())
                .exceptionally(error -> {
                    logger.warn("Failed to delete batch file {}", fileId, error);
                    return null;
                });
        } catch (Exception e) {
            logger.warn("Failed to delete batch file {}", fileId, e);
        }
    }

    /**
     * Validates the inputs, uploads the file via {@link FileService}, and builds a {@link BatchCreateRequest} with the assigned {@code fileId}.
     *
     * @param inputStream the input stream of the file to upload
     * @param fileName the name of the file to upload
     * @param parameters optional {@link BatchCreateRequest} providing additional parameters; {@code inputFileId} must not be set
     * @param waitForCompletion whether the caller waits for the batch job to complete
     * @return a {@link BatchCreateRequest} ready to be submitted, with {@code inputFileId} set
     * @throws IllegalArgumentException if {@code parameters.inputFileId} is already set
     */
    private BatchCreateRequest prepareRequest(InputStream inputStream, String fileName, BatchCreateRequest parameters, boolean waitForCompletion) {
        requireNonNull(inputStream, "inputstream cannot be null");
        requireNonNull(fileName, "fileName cannot be null");
        parameters = requireNonNullElseGet(parameters, () -> BatchCreateRequest.builder().build());

        if (nonNull(parameters.inputFileId()))
            throw new IllegalArgumentException(
                "parameters.inputFileId must not be set when submitting via file upload, the inputFileId is assigned automatically after upload");

        if (!waitForCompletion)
            validateAsyncCleanup(parameters);

        var projectSpace = resolveProjectSpace(parameters);
        var fileId = fileService.upload(FileUploadRequest.builder()
            .inputStream(inputStream)
            .fileName(fileName)
            .purpose(Purpose.BATCH)
            .projectId(projectSpace.projectId())
            .spaceId(projectSpace.spaceId())
            .transactionId(parameters.transactionId())
            .build()).id();
        return BatchCreateRequest.builder(parameters).inputFileId(fileId).build();
    }

    private static void validateAsyncCleanup(BatchCreateRequest request) {
        if (Boolean.TRUE.equals(request.removeUploadedFile()))
            throw new IllegalArgumentException("removeUploadedFile is not supported for the async method");

        if (Boolean.TRUE.equals(request.removeOutputFile()))
            throw new IllegalArgumentException("removeOutputFile is not supported for the async method");
    }
}
