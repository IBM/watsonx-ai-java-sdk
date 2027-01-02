/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.batch;

import java.util.List;

/**
 * The terminal batch details and deserialized output returned by {@link BatchService}.
 *
 * @param <T> the type of the response body in each batch result
 * @param batch the terminal details including the batch ID, status and error file ID
 * @param results the output entries, or an empty list when the batch has no output file
 */
public record BatchOutput<T>(BatchData batch, List<BatchResult<T>> results) {

    public BatchOutput {
        results = List.copyOf(results);
    }
}
