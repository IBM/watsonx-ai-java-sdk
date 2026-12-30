/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.batch;

import java.io.IOException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandler;
import com.ibm.watsonx.ai.core.exception.WatsonxException;
import com.ibm.watsonx.ai.core.http.SyncHttpInterceptor;

/**
 * Tracks whether an earlier POST could have started a job using the input file.
 */
final class BatchSubmission implements SyncHttpInterceptor {

    private WatsonxException rejection;
    private boolean uncertain;

    @Override
    public <T> HttpResponse<T> intercept(HttpRequest request, BodyHandler<T> handler, int index, Chain chain)
        throws IOException, InterruptedException {
        try {
            return chain.proceed(request, handler);
        } catch (WatsonxException failure) {
            int status = failure.statusCode();
            if (status == 400)
                rejection = failure;
            else if (status < 400 || status >= 500 || status == 408)
                uncertain = true;
            throw failure;
        } catch (IOException | InterruptedException | RuntimeException failure) {
            uncertain = true;
            throw failure;
        }
    }

    boolean wasRejected(WatsonxException failure) {
        return rejection == failure && !uncertain;
    }

    boolean hasUncertainAttempt() {
        return uncertain;
    }
}
