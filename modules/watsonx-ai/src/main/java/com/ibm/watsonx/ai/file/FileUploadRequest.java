/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.file;

import java.io.InputStream;
import com.ibm.watsonx.ai.WatsonxParameters;

/**
 * Represents a request to upload a file using the watsonx.ai Files APIs. Equality compares input streams by identity.
 * <p>
 * <b>Example usage:</b>
 *
 * <pre>{@code
 * FileUploadRequest.builder()
 *     .inputStream(is)
 *     .fileName("audio.mp3")
 *     .purpose(Purpose.BATCH)
 *     .build();
 * }</pre>
 */
public final class FileUploadRequest extends WatsonxParameters {
    private final InputStream inputStream;
    private final String fileName;
    private final Purpose purpose;

    private FileUploadRequest(Builder builder) {
        super(builder);
        inputStream = builder.inputStream;
        fileName = builder.fileName;
        purpose = builder.purpose;
    }

    /**
     * Returns the input stream of the file content to upload.
     *
     * @return the {@link InputStream} of the file
     */
    public InputStream inputStream() {
        return inputStream;
    }

    /**
     * Returns the name of the file to upload.
     *
     * @return the file name
     */
    public String fileName() {
        return fileName;
    }

    /**
     * Returns the purpose of the file upload.
     *
     * @return the {@link Purpose} of the file
     */
    public Purpose purpose() {
        return purpose;
    }

    /**
     * Returns a new {@link Builder} instance.
     * <p>
     * <b>Example usage:</b>
     *
     * <pre>{@code
     * FileUploadRequest.builder()
     *     .inputStream(is)
     *     .fileName("audio.mp3")
     *     .purpose(Purpose.BATCH)
     *     .build();
     * }</pre>
     *
     * @return {@link Builder} instance.
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Builder class for constructing {@link FileUploadRequest} instances with configurable parameters.
     */
    public final static class Builder extends WatsonxParameters.Builder<Builder> {
        private InputStream inputStream;
        private String fileName;
        private Purpose purpose;

        private Builder() {}

        /**
         * Sets the input stream of the file content to upload.
         *
         * @param inputStream the {@link InputStream} of the file
         */
        public Builder inputStream(InputStream inputStream) {
            this.inputStream = inputStream;
            return this;
        }

        /**
         * Sets the name of the file to upload.
         *
         * @param fileName the file name
         */
        public Builder fileName(String fileName) {
            this.fileName = fileName;
            return this;
        }

        /**
         * Sets the purpose of the file upload.
         *
         * @param purpose the {@link Purpose} of the file
         */
        public Builder purpose(Purpose purpose) {
            this.purpose = purpose;
            return this;
        }

        /**
         * Builds a {@link FileUploadRequest} instance using the configured parameters.
         *
         * @return a new instance of {@link FileUploadRequest}
         */
        public FileUploadRequest build() {
            return new FileUploadRequest(this);
        }
    }

    @Override
    public int hashCode() {
        final int prime = 31;
        int result = super.hashCode();
        result = prime * result + ((inputStream == null) ? 0 : System.identityHashCode(inputStream));
        result = prime * result + ((fileName == null) ? 0 : fileName.hashCode());
        result = prime * result + ((purpose == null) ? 0 : purpose.hashCode());
        return result;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj)
            return true;
        if (!super.equals(obj))
            return false;
        FileUploadRequest other = (FileUploadRequest) obj;
        if (inputStream != other.inputStream)
            return false;
        if (fileName == null) {
            if (other.fileName != null)
                return false;
        } else if (!fileName.equals(other.fileName))
            return false;
        return purpose == other.purpose;
    }

    @Override
    public String toString() {
        return "FileUploadRequest [projectId=" + projectId + ", spaceId=" + spaceId + ", transactionId=" + transactionId + ", inputStream="
            + inputStream + ", fileName=" + fileName + ", purpose=" + purpose + "]";
    }
}
