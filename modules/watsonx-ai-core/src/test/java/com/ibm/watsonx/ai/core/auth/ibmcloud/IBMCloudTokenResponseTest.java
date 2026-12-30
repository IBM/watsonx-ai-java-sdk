/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.core.auth.ibmcloud;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;

public class IBMCloudTokenResponseTest {

    @Test
    void should_not_print_the_tokens_of_the_token_response() {
        var response = new TokenResponse("secret-access", "secret-refresh", "Bearer", 3600, 1700000000, "scope");

        assertEquals("TokenResponse [accessToken=***, refreshToken=***, tokenType=Bearer, expiresIn=3600, expiration=1700000000, scope=scope]",
            response.toString());
        assertEquals("secret-access", response.accessToken());
        assertEquals("secret-refresh", response.refreshToken());
        assertEquals(response, new TokenResponse("secret-access", "secret-refresh", "Bearer", 3600, 1700000000, "scope"));
    }
}
