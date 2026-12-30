/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.core.auth.cp4d;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import org.junit.jupiter.api.Test;

public class CP4DTokenRecordsTest {

    @Test
    void should_not_print_the_secrets_of_the_token_request() {
        var request = new TokenRequest("user", "secret-password", "secret-api-key");

        assertEquals("TokenRequest [username=user, password=***, apiKey=***]", request.toString());
        assertEquals("secret-password", request.password());
        assertEquals("secret-api-key", request.apiKey());
        assertEquals(request, new TokenRequest("user", "secret-password", "secret-api-key"));
    }

    @Test
    void should_not_print_the_tokens_of_the_token_response() {
        var response = new TokenResponse("secret-access", "secret-refresh", "Bearer", 3600L, 1700000000L, "scope");

        assertEquals("TokenResponse [accessToken=***, refreshToken=***, tokenType=Bearer, expiresIn=3600, expiration=1700000000, scope=scope]",
            response.toString());
        assertEquals("secret-access", response.accessToken());
        assertEquals("secret-refresh", response.refreshToken());
    }

    @Test
    void should_not_fail_when_the_secrets_are_null() {
        assertFalse(new TokenRequest("user", null, null).toString().contains("null"));
        assertEquals("TokenResponse [accessToken=***, refreshToken=***, tokenType=null, expiresIn=null, expiration=null, scope=null]",
            new TokenResponse(null, null, null, null, null, null).toString());
    }
}
