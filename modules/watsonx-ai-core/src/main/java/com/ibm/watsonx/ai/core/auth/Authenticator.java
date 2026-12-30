/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.core.auth;

import java.util.concurrent.CompletableFuture;
import com.ibm.watsonx.ai.core.auth.cp4d.CP4DAuthenticator;
import com.ibm.watsonx.ai.core.auth.ibmcloud.IBMCloudAuthenticator;

/**
 * This interface defines a contract for obtaining a token that can be used to authorize or identify a request.
 *
 * @see IBMCloudAuthenticator
 * @see CP4DAuthenticator
 */
public interface Authenticator {

    /**
     * Returns an access token for authenticating requests.
     *
     * @return the access token as a {@link String}
     */
    String token();

    /**
     * Asynchronously retrieves an access token for authenticating requests.
     * <p>
     * This method is useful when token acquisition involves network calls, I/O operations, or potentially long-running computations. The returned
     * {@link CompletableFuture} will complete with the token when available.
     *
     * @return a {@link CompletableFuture} that will complete with the access token
     */
    CompletableFuture<String> tokenAsync();

    /**
     * Reports that the service rejected the supplied token as expired. Authenticators that cache tokens can discard that token so a subsequent
     * request retrieves a replacement. Implementations should preserve any newer token already cached. The default implementation does nothing.
     *
     * @param token the token used by the rejected request
     */
    default void invalidateToken(String token) {}

    /**
     * Returns the authentication scheme.
     *
     * @return the authentication scheme as a {@link String}
     */
    String scheme();
}
