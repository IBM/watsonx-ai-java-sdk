/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.textprocessing;

/**
 * Represents a reference to the default container of a watsonx.ai project or deployment space.
 *
 * @param path the fixed path of the file within the container, or {@code null} when the path is supplied at call time via
 *            {@link #toDataReference(String)}
 */
public record ContainerReference(String path) implements DocumentReference {

    @Override
    public String resolvePath(String objectName) {
        return path != null ? path : DocumentReference.super.resolvePath(objectName);
    }

    @Override
    public String resolveFilePath(String objectName) {
        if (path != null && (path.isBlank() || path.endsWith("/")))
            throw new IllegalArgumentException("A fixed ContainerReference input path must identify a file for upload or cleanup");
        return resolvePath(objectName);
    }

    /**
     * Produces a {@link DataReference} of type {@code container}.
     *
     * @param objectName the file path within the container, used when no fixed path is set
     * @return a {@link DataReference} with {@code type = "container"} and {@code location.path} set
     */
    @Override
    public DataReference toDataReference(String objectName) {
        return new DataReference(
            DataReference.TYPE_CONTAINER,
            null,
            new CosDataLocation(null, null, resolvePath(objectName))
        );
    }

    /**
     * Creates a reference to the default container with a path supplied at call time.
     *
     * @return the container reference
     */
    public static ContainerReference of() {
        return of(null);
    }

    /**
     * Creates a reference to a path in the default container.
     *
     * @param path the fixed path within the container, or {@code null} to supply the path at call time
     * @return the container reference
     */
    public static ContainerReference of(String path) {
        return new ContainerReference(path);
    }

}
