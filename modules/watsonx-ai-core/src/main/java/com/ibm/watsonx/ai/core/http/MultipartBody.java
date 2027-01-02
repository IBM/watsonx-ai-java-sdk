/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.core.http;

import static java.util.Objects.nonNull;
import static java.util.Objects.requireNonNull;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Represents a {@code multipart/form-data} HTTP request body.
 * <p>
 * <b>Example usage:</b>
 *
 * <pre>{@code
 * MultipartBody body = MultipartBody.builder()
 *     .addPart("model", "openai/whisper-tiny")
 *     .addPart("language", "it")
 *     .addInputStream("file", "audio.mp3", inputStream)
 *     .build();
 * }</pre>
 */
public final class MultipartBody {

    private static final String BOUNDARY = "----watsonx-ai-sdk";
    private static final String CRLF = "\r\n";
    private static final String CLOSING_BOUNDARY = "--" + BOUNDARY + "--" + CRLF;
    private final List<Part> parts;

    private MultipartBody(List<Part> parts) {
        this.parts = List.copyOf(parts);
    }

    /**
     * Returns the value to be used as the {@code Content-Type} HTTP header, including the boundary parameter.
     *
     * @return a string of the form {@code multipart/form-data; boundary=<boundary>}
     */
    public String contentType() {
        return "multipart/form-data; boundary=" + BOUNDARY;
    }

    /**
     * Returns the raw bytes of the serialized multipart body.
     *
     * @return the body as a byte array
     */
    public byte[] body() {
        try (var out = new ByteArrayOutputStream()) {
            for (Part part : parts) {
                out.write(part.headers().getBytes(StandardCharsets.UTF_8));
                if (nonNull(part.file()))
                    Files.copy(part.file(), out);
                else
                    out.write(part.content());
                out.write(CRLF.getBytes(StandardCharsets.UTF_8));
            }
            out.write(CLOSING_BOUNDARY.getBytes(StandardCharsets.UTF_8));
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Returns a publisher that reads file parts during transmission. Each subscription opens the files again, so they must remain available and
     * unchanged throughout the request, including retries.
     *
     * @return the repeatable body publisher
     * @throws FileNotFoundException if a file part cannot be opened
     */
    public BodyPublisher bodyPublisher() throws FileNotFoundException {
        var publishers = new ArrayList<BodyPublisher>();
        for (Part part : parts) {
            publishers.add(BodyPublishers.ofString(part.headers()));
            publishers.add(nonNull(part.file()) ? BodyPublishers.ofFile(part.file()) : BodyPublishers.ofByteArray(part.content()));
            publishers.add(BodyPublishers.ofString(CRLF));
        }
        publishers.add(BodyPublishers.ofString(CLOSING_BOUNDARY));
        return BodyPublishers.concat(publishers.toArray(BodyPublisher[]::new));
    }

    private record Part(String fieldName, String fileName, String contentType, byte[] content, Path file) {

        private String headers() {
            var disposition = "--" + BOUNDARY + CRLF + "Content-Disposition: form-data; name=\"" + escape(fieldName) + "\"";
            if (nonNull(fileName))
                disposition += "; filename=\"" + escape(fileName) + "\"";
            return disposition + CRLF + "Content-Type: " + contentType + CRLF + CRLF;
        }
    }

    // Escapes characters that could break out of the Content-Disposition header.
    private static String escape(String value) {
        return value.replace("\r", "%0D").replace("\n", "%0A").replace("\"", "%22");
    }

    /**
     * Returns a new {@link Builder} instance.
     * <p>
     * <b>Example usage:</b>
     *
     * <pre>{@code
     * MultipartBody body = MultipartBody.builder()
     *     .addPart("model", "openai/whisper-tiny")
     *     .addPart("language", "it")
     *     .addInputStream("file", "audio.mp3", inputStream)
     *     .build();
     * }</pre>
     *
     * @return {@link Builder} instance.
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Builder class for constructing {@link MultipartBody} instance.
     */
    public static final class Builder {
        private final List<Part> parts = new ArrayList<>();

        /**
         * Creates a new {@code Builder}.
         */
        private Builder() {}

        /**
         * Adds a plain-text form field.
         *
         * @param name the form field name.
         * @param value the field value.
         */
        public Builder addPart(String name, String value) {
            requireNonNull(name, "The name must be provided");
            requireNonNull(value, "The value must be provided");

            parts.add(new Part(name, null, "text/plain; charset=UTF-8",
                value.getBytes(StandardCharsets.UTF_8), null));
            return this;
        }

        /**
         * Adds a binary form field whose content is read from the given {@link InputStream}.
         *
         * @param name the form field name.
         * @param fileName the filename to advertise in the {@code Content-Disposition} header.
         * @param is the input stream to read.
         */
        public Builder addInputStream(String name, String fileName, InputStream is) {
            requireNonNull(name, "The name must be provided");
            requireNonNull(fileName, "The fileName must be provided");
            requireNonNull(is, "The inputstream must be provided");

            try {
                parts.add(new Part(name, fileName, "application/octet-stream", is.readAllBytes(), null));
                return this;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        /**
         * Adds a binary form field backed by a file. Its contents are read when the body is sent or materialized.
         *
         * @param name the form field name
         * @param fileName the name to advertise in the {@code Content-Disposition} header
         * @param file the path to read
         * @return this builder
         */
        public Builder addFile(String name, String fileName, Path file) {
            requireNonNull(name, "The name must be provided");
            requireNonNull(fileName, "The fileName must be provided");
            requireNonNull(file, "The file path must be provided");
            parts.add(new Part(name, fileName, "application/octet-stream", null, file));
            return this;
        }

        /**
         * Builds a {@link MultipartBody} instance using the configured parameters.
         *
         * @return a new instance of {@link MultipartBody}
         */
        public MultipartBody build() {
            if (parts.isEmpty())
                throw new IllegalStateException("Cannot build multipart body with no parts");

            return new MultipartBody(parts);
        }
    }
}
