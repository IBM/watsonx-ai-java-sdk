/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.textprocessing.schema.create;

import static java.util.Objects.isNull;
import static java.util.Objects.nonNull;
import static java.util.Objects.requireNonNull;
import static java.util.Objects.requireNonNullElse;
import static java.util.Optional.ofNullable;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.ibm.watsonx.ai.WatsonxService.ScopedService;
import com.ibm.watsonx.ai.core.internal.Polling;
import com.ibm.watsonx.ai.core.auth.Authenticator;
import com.ibm.watsonx.ai.project.ProjectService;
import com.ibm.watsonx.ai.textprocessing.ContainerReference;
import com.ibm.watsonx.ai.textprocessing.CosReference;
import com.ibm.watsonx.ai.textprocessing.CosUrl;
import com.ibm.watsonx.ai.textprocessing.DeleteFileRequest;
import com.ibm.watsonx.ai.textprocessing.DocumentReference;
import com.ibm.watsonx.ai.textprocessing.Status;
import com.ibm.watsonx.ai.textprocessing.UploadRequest;
import com.ibm.watsonx.ai.textprocessing.schema.create.CreateSchemaResponse.CreateSchemaResult;
import com.ibm.watsonx.ai.textprocessing.storage.internal.ContainerStorage;

/**
 * Service class to interact with IBM watsonx.ai Create Schema APIs.
 * <p>
 * <b>Example usage:</b>
 *
 * <pre>{@code
 * CreateSchemaService createSchemaService = CreateSchemaService.builder()
 *   .baseUrl("https://...")    // or use CloudRegion
 *   .cosUrl("https://...")     // or use CosUrl
 *   .apiKey("my-api-key")      // creates an IBM Cloud Authenticator
 *   .projectId("project-id")
 *   .documentReference("<connection_id>", "<bucket-name>")
 *   .build();
 *
 * CreateSchemaResponse response = createSchemaService.startCreateSchema("myfile.pdf")
 * }</pre>
 *
 * To use a custom authentication mechanism, configure it explicitly with {@code authenticator(Authenticator)}.
 *
 * @see Authenticator
 */
public class CreateSchemaService extends ScopedService {
    private static final Logger logger = LoggerFactory.getLogger(CreateSchemaService.class);
    private final String cosUrl;
    private final DocumentReference documentReference;
    private final ContainerStorage containerStorage;
    private final CreateSchemaRestClient client;

    private CreateSchemaService(Builder builder) {
        super(builder);
        requireNonNull(builder.authenticator(), "authenticator cannot be null");
        var tmpUrl = requireNonNullElse(builder.cosUrl, "");
        cosUrl = tmpUrl.endsWith("/") ? tmpUrl.substring(0, tmpUrl.length() - 1) : tmpUrl;
        documentReference = requireNonNull(builder.documentReference, "documentReference value cannot be null");
        containerStorage = new ContainerStorage(builder.projectService, baseUrl, builder.platformUrl, cosUrl, builder.authenticator(),
            builder.cosAuthenticator, httpClient, timeout, logRequests, logResponses, requestLogger, requestLogLevel, responseLogger,
            responseLogLevel, verifySsl);
        client = CreateSchemaRestClient.builder()
            .cosUrl(cosUrl)
            .baseUrl(baseUrl)
            .version(version)
            .logRequests(logRequests)
            .logResponses(logResponses)
            .requestLogger(requestLogger, requestLogLevel)
            .responseLogger(responseLogger, responseLogLevel)
            .timeout(timeout)
            .authenticator(builder.authenticator())
            .cosAuthenticator(builder.cosAuthenticator)
            .httpClient(httpClient)
            .verifySsl(verifySsl)
            .build();
    }

    /**
     * Starts the create schema process for a document that already exists in the configured {@link #documentReference document reference}.
     * <p>
     * The {@code absolutePath} parameter identifies the location of the file <b>inside the document reference</b> (not a local filesystem path).
     * <p>
     * If you want to process a <b>local file</b>, use {@link #uploadAndStartCreateSchema(File)} instead.
     *
     * @param absolutePath The location of the document to be processed.
     * @return A {@link CreateSchemaResponse} representing the submitted request and its current status.
     *
     * @see #uploadAndStartCreateSchema(File)
     */
    public CreateSchemaResponse startCreateSchema(String absolutePath) throws CreateSchemaException {
        return startCreateSchema(absolutePath, null);
    }

    /**
     * Starts the create schema process for a document that already exists in the configured {@link #documentReference document reference}.
     * <p>
     * The {@code absolutePath} parameter identifies the location of the file <b>inside the document reference</b> (not a local filesystem path).
     * <p>
     * If you want to process a <b>local file</b>, use {@link #uploadAndStartCreateSchema(File, CreateSchemaParameters)} instead.
     *
     * @param absolutePath The location of the document to be processed.
     * @param parameters The configuration parameters for create schema.
     * @return A {@link CreateSchemaResponse} representing the submitted request and its current status.
     *
     * @see #uploadAndStartCreateSchema(File, CreateSchemaParameters)
     */
    public CreateSchemaResponse startCreateSchema(String absolutePath, CreateSchemaParameters parameters) throws CreateSchemaException {
        return startCreateSchema(UUID.randomUUID().toString(), absolutePath, parameters, false);
    }

    /**
     * Uploads a local file in the configured {@link #documentReference document reference} and starts the create schema process.
     *
     * @param file The local file to be uploaded and processed.
     * @return A {@link CreateSchemaResponse} representing the submitted request and its current status.
     *
     * @see #uploadAndStartCreateSchema(File, CreateSchemaParameters)
     */
    public CreateSchemaResponse uploadAndStartCreateSchema(File file) throws CreateSchemaException {
        return uploadAndStartCreateSchema(file, null);
    }

    /**
     * Uploads a local file in the configured {@link #documentReference document reference} and starts the create schema process.
     *
     * @param file The local file to be uploaded and processed.
     * @param parameters The configuration parameters for create schema.
     * @return A {@link CreateSchemaResponse} representing the submitted request and its current status.
     */
    public CreateSchemaResponse uploadAndStartCreateSchema(File file, CreateSchemaParameters parameters) throws CreateSchemaException {
        requireNonNull(file);

        if (file.isDirectory())
            throw new CreateSchemaException("directory_not_allowed", "The file can not be a directory");

        var requestId = UUID.randomUUID().toString();

        try (var inputStream = new BufferedInputStream(new FileInputStream(file))) {
            upload(requestId, inputStream, file.getName(), parameters, false);
            return startCreateSchema(requestId, file.getName(), parameters, false);
        } catch (FileNotFoundException e) {
            throw new CreateSchemaException("file_not_found", e.getMessage(), e);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Uploads an {@code InputStream} in the configured {@link #documentReference document reference} and starts the create schema process.
     *
     * @param is The input stream of the file to be uploaded and processed.
     * @param fileName The name of the file to be uploaded and processed.
     * @return A {@link CreateSchemaResponse} representing the submitted request and its current status.
     * @see #uploadAndStartCreateSchema(InputStream, String, CreateSchemaParameters)
     */
    public CreateSchemaResponse uploadAndStartCreateSchema(InputStream is, String fileName) throws CreateSchemaException {
        return uploadAndStartCreateSchema(is, fileName, null);
    }

    /**
     * Uploads an {@code InputStream} in the configured {@link #documentReference document reference} and starts the create schema process.
     *
     * @param is The input stream of the file to be uploaded and processed.
     * @param fileName The name of the file to be uploaded and processed.
     * @param parameters The configuration parameters for create schema.
     * @return A {@link CreateSchemaResponse} representing the submitted request and its current status.
     */
    public CreateSchemaResponse uploadAndStartCreateSchema(InputStream is, String fileName, CreateSchemaParameters parameters)
        throws CreateSchemaException {
        var requestId = UUID.randomUUID().toString();
        upload(requestId, is, fileName, parameters, false);
        return startCreateSchema(requestId, fileName, parameters, false);
    }

    /**
     * Starts the create schema process for a file that is already present in the configured {@link #documentReference document reference} and waits
     * until the schema is created.
     *
     * @param absolutePath The absolute path of the file.
     * @return A {@link CreateSchemaResult} with the generated schema.
     * @see #createSchemaAndFetch(String, CreateSchemaParameters)
     */
    public CreateSchemaResult createSchemaAndFetch(String absolutePath) throws CreateSchemaException {
        return createSchemaAndFetch(absolutePath, null);
    }

    /**
     * Starts the create schema process for a file that is already present in the configured {@link #documentReference document reference} and waits
     * until the schema is created.
     *
     * @param absolutePath The path of the document to create schema from.
     * @param parameters The configuration parameters for create schema.
     * @return A {@link CreateSchemaResult} with the generated schema.
     */
    public CreateSchemaResult createSchemaAndFetch(String absolutePath, CreateSchemaParameters parameters) throws CreateSchemaException {
        return createSchemaAndFetch(UUID.randomUUID().toString(), absolutePath, parameters);
    }

    /**
     * Uploads a local file in the configured {@link #documentReference document reference}, starts create schema process and waits until the schema
     * is created.
     *
     * @param file The local file to be uploaded and processed.
     * @return A {@link CreateSchemaResult} with the generated schema.
     * @see #uploadCreateSchemaAndFetch(File, CreateSchemaParameters)
     */
    public CreateSchemaResult uploadCreateSchemaAndFetch(File file) throws CreateSchemaException {
        return uploadCreateSchemaAndFetch(file, null);
    }

    /**
     * Uploads a local file in the configured {@link #documentReference document reference}, starts create schema process and waits until the schema
     * is created.
     *
     * @param file The local file to be uploaded and processed.
     * @param parameters The configuration parameters for create schema.
     * @return A {@link CreateSchemaResult} with the generated schema.
     */
    public CreateSchemaResult uploadCreateSchemaAndFetch(File file, CreateSchemaParameters parameters) throws CreateSchemaException {
        var requestId = UUID.randomUUID().toString();

        try (var inputStream = new BufferedInputStream(new FileInputStream(file))) {
            upload(requestId, inputStream, file.getName(), parameters, true);
            return createSchemaAndFetch(requestId, file.getName(), parameters);
        } catch (FileNotFoundException e) {
            throw new CreateSchemaException("file_not_found", e.getMessage(), e);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Uploads an {@code InputStream} in the configured {@link #documentReference document reference}, starts create schema process and waits until
     * the schema is created.
     *
     * @param is The input stream of the file to be uploaded and processed.
     * @param fileName The name of the file to be uploaded and processed.
     * @return A {@link CreateSchemaResult} with the generated schema.
     * @see #uploadCreateSchemaAndFetch(InputStream, String, CreateSchemaParameters)
     */
    public CreateSchemaResult uploadCreateSchemaAndFetch(InputStream is, String fileName) throws CreateSchemaException {
        return uploadCreateSchemaAndFetch(is, fileName, null);
    }

    /**
     * Uploads an {@code InputStream} in the configured {@link #documentReference document reference}, starts create schema process and waits until
     * the schema is created.
     *
     * @param is The input stream of the file to be uploaded and processed.
     * @param fileName The name of the file to be uploaded and processed.
     * @param parameters The configuration parameters for create schema.
     * @return A {@link CreateSchemaResult} with the generated schema.
     */
    public CreateSchemaResult uploadCreateSchemaAndFetch(InputStream is, String fileName, CreateSchemaParameters parameters)
        throws CreateSchemaException {
        var requestId = UUID.randomUUID().toString();
        upload(requestId, is, fileName, parameters, true);
        return createSchemaAndFetch(requestId, fileName, parameters);
    }

    /**
     * Retrieves the results of a create schema request by its unique identifier.
     * <p>
     * This operation fetches the details and results of a previously submitted create schema request. Note that the retention period for results is 2
     * days. If the request is older than 2 days, the results will no longer be available.
     *
     * @param id The unique identifier of the create schema request.
     * @return A {@link CreateSchemaResponse} containing the results of the request.
     */
    public CreateSchemaResponse fetchRequest(String id) {
        return fetchRequest(id, CreateSchemaFetchParameters.builder().build());
    }

    /**
     * Retrieves the results of a create schema request by its unique identifier.
     * <p>
     * This operation fetches the details and results of a previously submitted create schema request. Note that the retention period for results is 2
     * days. If the request is older than 2 days, the results will no longer be available.
     *
     * @param id The unique identifier of the create schema request.
     * @param parameters Parameters to specify the project or space context in which the request was made.
     * @return A {@link CreateSchemaResponse} containing the results of the request.
     */
    public CreateSchemaResponse fetchRequest(String id, CreateSchemaFetchParameters parameters) {
        requireNonNull(parameters, "parameters cannot be null");
        return fetchCreateSchemaRequest(UUID.randomUUID().toString(), id, parameters);
    }

    /**
     * Uploads a file in the configured {@link #documentReference document reference}.
     *
     * @param file the file to be uploaded
     * @return {@code true} if the upload request was successfully sent
     * @throws CreateSchemaException if the file cannot be found or an error occurs during upload
     */
    public boolean uploadFile(File file) throws CreateSchemaException {
        try (var inputStream = new BufferedInputStream(new FileInputStream(file))) {
            return uploadFile(inputStream, file.getName());
        } catch (FileNotFoundException e) {
            throw new CreateSchemaException("file_not_found", e.getMessage(), e);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Uploads an input stream in the configured {@link #documentReference document reference}.
     *
     * @param inputStream the input stream to be uploaded
     * @param fileName the name of the file associated with the input stream
     * @return {@code true} if the upload request was successfully sent
     */
    public boolean uploadFile(InputStream inputStream, String fileName) {
        var requestId = UUID.randomUUID().toString();
        return upload(requestId, inputStream, fileName, null, false);
    }

    /**
     * Deletes a file from the specified bucket.
     *
     * @param bucketName The name of the bucket.
     * @param fileName The name of the file to delete.
     * @return true if the file was successfully deleted, false otherwise.
     */
    public boolean deleteFile(String bucketName, String fileName) {
        return deleteFile(null, bucketName, fileName);
    }

    /**
     * Deletes a file from the specified bucket.
     *
     * @param bucketName The name of the bucket.
     * @param fileName The name of the file to delete.
     * @return true if the file was successfully deleted, false otherwise.
     */
    public boolean deleteFile(String transactionId, String bucketName, String fileName) {
        if (documentReference instanceof ContainerReference) {
            try {
                return containerStorage.get(projectId, spaceId).deleteFile(transactionId, fileName);
            } catch (FileNotFoundException e) {
                return false;
            }
        }
        requireCosUrl();
        return client.deleteFile(DeleteFileRequest.of(transactionId, bucketName, fileName));
    }

    /**
     * Cancels an existing job and retains its metadata. This overload has the same effect as {@link #cancelRequest(String)}.
     *
     * @param id the job ID
     * @return true if the request was accepted, or false if the job was not found
     */
    public boolean deleteRequest(String id) {
        return cancelRequest(id);
    }

    /**
     * Cancels an existing job and retains its metadata.
     *
     * @param id the job ID
     * @return true if the request was accepted, or false if the job was not found
     */
    public boolean cancelRequest(String id) {
        return deleteRequest(id, CreateSchemaDeleteParameters.builder().build());
    }

    /**
     * Cancels a job and permanently removes its metadata.
     *
     * @param id the job ID
     * @return true if the request was accepted, or false if the job was not found
     */
    public boolean deleteRequestPermanently(String id) {
        return deleteRequest(id, CreateSchemaDeleteParameters.builder().hardDelete(true).build());
    }

    /**
     * Deletes a create schema request.
     * <p>
     * This operation cancels the specified create schema request. If the {@code hardDelete} parameter is set to {@code true}, it will also delete the
     * associated job metadata.
     *
     * @param id The unique identifier of the create schema request to delete.
     * @param parameters Parameters specifying the space or project context, and whether to perform a hard delete.
     * @return {@code true} if the request was successfully deleted; {@code false} otherwise.
     */
    public boolean deleteRequest(String id, CreateSchemaDeleteParameters parameters) {

        requireNonNull(id, "The id can not be null");
        requireNonNull(parameters, "parameters cannot be null");

        var builder = CreateSchemaDeleteParameters.builder();
        ofNullable(parameters.projectId()).ifPresent(builder::projectId);
        ofNullable(parameters.spaceId()).ifPresent(builder::spaceId);

        if (isNull(parameters.projectId()) && isNull(parameters.spaceId()))
            builder.projectId(projectId).spaceId(spaceId);

        var p = builder
            .transactionId(parameters.transactionId())
            .hardDelete(parameters.hardDelete().orElse(null))
            .build();

        var request = new DeleteRequest(parameters.transactionId(), id, p);
        return client.deleteRequest(request);
    }

    /**
     * Returns a new {@link Builder} instance.
     * <p>
     * <b>Example usage:</b>
     *
     * <pre>{@code
     * CreateSchemaService createSchemaService = CreateSchemaService.builder()
     *   .baseUrl("https://...")    // or use CloudRegion
     *   .cosUrl("https://...")     // or use CosUrl
     *   .apiKey("my-api-key")      // creates an IBM Cloud Authenticator
     *   .projectId("project-id")
     *   .documentReference("<connection_id>", "<bucket-name>")
     *   .build();
     *
     * CreateSchemaResponse response = createSchemaService.startCreateSchema("myfile.pdf")
     * }</pre>
     *
     * @return {@link Builder} instance.
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Builder class for constructing {@link CreateSchemaService} instances with configurable parameters.
     */
    public final static class Builder extends ScopedService.Builder<Builder> {
        private String cosUrl;
        private Authenticator cosAuthenticator;
        private DocumentReference documentReference;
        private ProjectService projectService;
        private String platformUrl;

        private Builder() {}

        /**
         * Specifies the Cloud Object Storage (COS) base URL to be used for reading and writing files.
         *
         * @param cosUrl The base COS URL as a string.
         */
        public Builder cosUrl(String cosUrl) {
            this.cosUrl = cosUrl;
            return this;
        }

        /**
         * Specifies a custom authenticator for Cloud Object Storage (COS) operations.
         * <p>
         * This allows using a different API key or authentication method for COS when it is deployed in a different environment or region than the
         * main service. If not specified, the main service authenticator will be used.
         *
         * @param cosAuthenticator The {@link Authenticator} to use for COS operations.
         */
        public Builder cosAuthenticator(Authenticator cosAuthenticator) {
            this.cosAuthenticator = cosAuthenticator;
            return this;
        }

        /**
         * Specifies the Cloud Object Storage (COS) base URL to be used for reading and writing files.
         *
         * @param cosUrl A {@link CosUrl} instance wrapping the COS base URL.
         */
        public Builder cosUrl(CosUrl cosUrl) {
            requireNonNull(cosUrl, "cosUrl cannot be null");
            return cosUrl(cosUrl.value());
        }

        /**
         * Specifies the Cloud Object Storage connection and bucket where the input files are stored.
         *
         * @param documentReference Reference to the Cloud Object Storage.
         */
        public Builder documentReference(CosReference documentReference) {
            return documentReference((DocumentReference) documentReference);
        }

        /**
         * Sets the COS connection or managed container where the input documents are stored.
         *
         * @param documentReference the input document location
         */
        public Builder documentReference(DocumentReference documentReference) {
            this.documentReference = documentReference;
            return this;
        }

        /**
         * Sets the service used to look up project container storage for a custom ML endpoint.
         *
         * @param projectService the project metadata service
         */
        public Builder projectService(ProjectService projectService) {
            this.projectService = projectService;
            return this;
        }

        /**
         * Sets the data platform base URL used to look up project and space container storage for a custom ML endpoint.
         *
         * @param platformUrl platform API URL without an API path
         */
        public Builder platformUrl(String platformUrl) {
            this.platformUrl = requireNonNull(platformUrl, "platformUrl cannot be null");
            return this;
        }

        /**
         * Specifies the Cloud Object Storage connection and bucket where the input files are stored.
         *
         * @param connectionId The id of the COS connection asset.
         * @param bucket The name of the bucket containing the input documents.
         */
        public Builder documentReference(String connectionId, String bucket) {
            return documentReference(CosReference.of(connectionId, bucket));
        }

        /**
         * Builds a {@link CreateSchemaService} instance using the configured parameters.
         *
         * @return a new instance of {@link CreateSchemaService}
         */
        public CreateSchemaService build() {
            return new CreateSchemaService(this);
        }
    }

    //
    // Retrieves the results of a create schema request by its unique identifier.
    //
    private CreateSchemaResponse fetchCreateSchemaRequest(String requestId, String id, CreateSchemaFetchParameters parameters) {
        return fetchCreateSchemaRequest(requestId, id, parameters, timeout);
    }

    private CreateSchemaResponse fetchCreateSchemaRequest(String requestId, String id, CreateSchemaFetchParameters parameters,
        Duration requestTimeout) {
        requireNonNull(requestId, "The requestId can not be null");
        requireNonNull(id, "The id can not be null");

        var builder = CreateSchemaFetchParameters.builder();
        ofNullable(parameters.projectId()).ifPresent(builder::projectId);
        ofNullable(parameters.spaceId()).ifPresent(builder::spaceId);

        if (isNull(parameters.projectId()) && isNull(parameters.spaceId()))
            builder.projectId(projectId).spaceId(spaceId);

        var p = builder
            .transactionId(parameters.transactionId())
            .build();

        var request = new FetchDetailsRequest(requestId, id, p);
        return client.fetchRequestDetails(request, requestTimeout);
    }

    //
    // Start the create schema and wait until the result is ready.
    //
    private CreateSchemaResult createSchemaAndFetch(String requestId, String absolutePath, CreateSchemaParameters parameters)
        throws CreateSchemaException {
        requireNonNull(requestId, "requestId cannot be null");
        requireNonNull(absolutePath, "absolutePath cannot be null");

        boolean removeUploadedFile = nonNull(parameters) && parameters.isRemoveUploadedFile();
        var reference = resolveDocumentReference(parameters);
        var sourcePath = removeUploadedFile ? reference.resolveFilePath(absolutePath) : reference.resolvePath(absolutePath);
        if (removeUploadedFile && reference instanceof CosReference)
            requireCosUrl();
        // Keep the COS object if starting or polling the job did not yield a terminal result.
        var createSchemaResponse = startCreateSchema(requestId, sourcePath, parameters, true);
        try {
            return getCreateSchemaResult(createSchemaResponse);

        } finally {

            if (removeUploadedFile) {
                try {
                    if (reference instanceof CosReference cosReference) {
                        client.deleteFileAsync(DeleteFileRequest.of(requestId, cosReference.bucket(), sourcePath))
                            .exceptionally(error -> {
                                logger.warn("Failed to delete uploaded file {}", sourcePath, error);
                                return false;
                            });
                    } else {
                        var scope = resolveProjectSpace(parameters);
                        containerStorage.get(scope.projectId(), scope.spaceId()).deleteFileAsync(requestId, sourcePath);
                    }
                } catch (Exception e) {
                    logger.warn("Failed to delete uploaded file {}", sourcePath, e);
                }
            }
        }
    }

    //
    // Uploads an inputstream to the Cloud Object Storage.
    //
    private boolean upload(String requestId, InputStream is, String fileName, CreateSchemaParameters parameters, boolean waitForCompletion) {
        requireNonNull(requestId, "requestId value cannot be null");
        requireNonNull(is, "is value cannot be null");
        requireNonNull(fileName, "fileName value cannot be null");

        boolean removeUploadedFile = nonNull(parameters) && parameters.isRemoveUploadedFile();
        var documentReference = resolveDocumentReference(parameters);

        if (!waitForCompletion && removeUploadedFile)
            throw new IllegalArgumentException(
                "The asynchronous version of startCreateSchema doesn't allow the use of the \"removeUploadedFile\" parameter");

        var sourcePath = documentReference.resolveFilePath(fileName);
        if (documentReference instanceof CosReference cosReference) {
            requireCosUrl();
            return client.uploadFile(UploadRequest.of(requestId, cosReference.bucket(), is, sourcePath));
        }
        var scope = resolveProjectSpace(parameters);
        return containerStorage.get(scope.projectId(), scope.spaceId()).upload(requestId, is, sourcePath);
    }

    private DocumentReference resolveDocumentReference(CreateSchemaParameters parameters) {
        return requireNonNullElse(parameters == null ? null : parameters.documentReference(), documentReference);
    }

    private void requireCosUrl() {
        if (cosUrl.isBlank())
            throw new IllegalStateException("Set cosUrl(String) on the service builder to access files in a CosReference.");
    }

    //
    // Starts the create schema process.
    //
    private CreateSchemaResponse startCreateSchema(String requestId, String path, CreateSchemaParameters parameters, boolean waitUntilJobIsDone)
        throws CreateSchemaException {
        requireNonNull(path);
        requireNonNull(requestId);

        String projectId = null;
        String spaceId = null;
        boolean removeUploadedFile = false;
        var documentReference = resolveDocumentReference(parameters);
        Parameters params = null;
        Duration timeout = this.timeout;
        String transactionId = null;

        if (nonNull(parameters)) {
            removeUploadedFile = parameters.isRemoveUploadedFile();
            projectId = parameters.projectId();
            spaceId = parameters.spaceId();
            params = parameters.toParameters();
            timeout = requireNonNullElse(parameters.timeout(), timeout);
            transactionId = parameters.transactionId();
        } else
            // This is needed to avoid "ocr_mode" equals "null" or "" in request body.
            params = CreateSchemaParameters.builder().build().toParameters();

        if (isNull(projectId) && isNull(spaceId)) {
            projectId = this.projectId;
            spaceId = this.spaceId;
        }

        if (!waitUntilJobIsDone && removeUploadedFile)
            throw new IllegalArgumentException(
                "The asynchronous version of startCreateSchema doesn't allow the use of the \"removeUploadedFile\" parameter");

        var createSchemaRequest = new CreateSchemaRequest(
            projectId,
            spaceId,
            documentReference.toDataReference(path),
            params
        );

        var request = new StartCreateSchemaRequest(requestId, transactionId, createSchemaRequest);
        var response = client.startRequest(request);

        if (!waitUntilJobIsDone)
            return response;

        Status status = Status.fromValue(response.entity().results().status());
        if (status == Status.COMPLETED || status == Status.FAILED)
            return response;

        var pollingBudget = timeout;
        var polling = Polling.start(pollingBudget, () -> pollingTimeout(path, pollingBudget));
        String processId = response.metadata().id();

        try {
            do {
                var requestTimeout = polling.awaitNext();

                try {
                    response = fetchCreateSchemaRequest(requestId, processId, CreateSchemaFetchParameters.builder()
                        .projectId(projectId)
                        .spaceId(spaceId)
                        .transactionId(transactionId)
                        .build(), requestTimeout);
                } catch (RuntimeException e) {
                    throw polling.translateFailure(e);
                }

                polling.checkDeadline();

                status = Status.fromValue(response.entity().results().status());
                logger.debug("Create schema status: {} for request {}", status, processId);

            } while (status != Status.FAILED && status != Status.COMPLETED);

        } catch (InterruptedException e) {

            var failure = new CreateSchemaException("interrupted", e.getMessage(), e);

            try {
                cleanUpAbortedJob(processId, projectId, spaceId, transactionId, failure);
            } finally {
                Thread.currentThread().interrupt();
            }

            throw failure;

        } catch (RuntimeException e) {
            cleanUpAbortedJob(processId, projectId, spaceId, transactionId, e);
            throw e;
        }

        return response;
    }

    private CreateSchemaException pollingTimeout(String path, Duration timeout) {
        return new CreateSchemaException("timeout",
            "Execution to create schema for %s file took longer than the timeout set by %s milliseconds".formatted(path, timeout.toMillis()));
    }

    private void cleanUpAbortedJob(String processId, String projectId, String spaceId, String transactionId,
        RuntimeException failure) {
        if (isNull(processId))
            return;

        boolean wasInterrupted = Thread.interrupted();
        try {
            deleteRequest(processId, CreateSchemaDeleteParameters.builder()
                .projectId(projectId)
                .spaceId(spaceId)
                .transactionId(transactionId)
                .build());
        } catch (Exception e) {
            failure.addSuppressed(e);
            logger.warn("Failed to cancel create schema job {}", processId, e);
        } finally {
            if (wasInterrupted)
                Thread.currentThread().interrupt();
        }
    }

    //
    // Returns the completed schema result or reports the terminal failure.
    //
    private CreateSchemaResult getCreateSchemaResult(CreateSchemaResponse createSchemaResponse) throws CreateSchemaException {
        var result = createSchemaResponse.entity().results();
        Status status = Status.fromValue(result.status());

        return switch(status) {
            case COMPLETED -> result;
            case FAILED -> {
                var error = result.error();
                if (isNull(error))
                    throw new CreateSchemaException("generic_error", "The schema creation failed without error details");
                throw new CreateSchemaException(error.code(), error.message());
            }
            default -> throw new CreateSchemaException("generic_error", "Status %s not managed".formatted(status));
        };
    }
}
