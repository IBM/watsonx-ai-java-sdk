/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.textprocessing;

import static java.util.Objects.requireNonNull;

/**
 * Represents a reference to a document used as input or output in a text processing operation.
 *
 * @see CosReference
 * @see ContainerReference
 */
public sealed interface DocumentReference permits CosReference, ContainerReference {

    /**
     * Resolves the location used by this reference from the fixed path or the name supplied for the operation.
     *
     * @param objectName the file path or object key supplied for the operation
     * @return the effective path or key
     */
    default String resolvePath(String objectName) {
        return requireNonNull(objectName, "objectName can't be null");
    }

    /**
     * Resolves the path for an operation that requires an individual file.
     *
     * @param objectName the file path or object key supplied for the operation
     * @return the effective file path or key
     */
    default String resolveFilePath(String objectName) {
        return resolvePath(objectName);
    }

    /**
     * Produces a {@link DataReference} suitable for sending to the watsonx.ai API.
     *
     * @param objectName the file path or object key used at call time
     * @return a fully formed {@link DataReference}
     */
    DataReference toDataReference(String objectName);
}
