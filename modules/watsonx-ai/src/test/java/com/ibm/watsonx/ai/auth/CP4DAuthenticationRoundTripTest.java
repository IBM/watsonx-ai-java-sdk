/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import com.ibm.watsonx.ai.core.Json;
import com.ibm.watsonx.ai.core.auth.cp4d.TokenRequest;
import com.ibm.watsonx.ai.core.auth.cp4d.TokenResponse;

public class CP4DAuthenticationRoundTripTest {

    @Test
    void should_round_trip_the_legacy_api_key_token_request() {
        var request = new TokenRequest("example-user", null, "example-key");

        var json = Json.toJson(request);

        JSONAssert.assertEquals("""
            {"username": "example-user", "api_key": "example-key"}
            """, json, true);
        assertEquals(request, Json.fromJson(json, TokenRequest.class));
    }

    @Test
    void should_round_trip_the_legacy_password_token_request() {
        var request = new TokenRequest("example-user", "example-password", null);

        var json = Json.toJson(request);

        JSONAssert.assertEquals("""
            {"username": "example-user", "password": "example-password"}
            """, json, true);
        assertEquals(request, Json.fromJson(json, TokenRequest.class));
    }

    @Test
    void should_round_trip_the_iam_token_response() {
        var response = new TokenResponse("example-access", "example-refresh", "Bearer", 3600L, 1735689600L, "ibm openid");

        var json = Json.toJson(response);

        JSONAssert.assertEquals("""
            {
                "access_token": "example-access",
                "refresh_token": "example-refresh",
                "token_type": "Bearer",
                "expires_in": 3600,
                "expiration": 1735689600,
                "scope": "ibm openid"
            }
            """, json, true);
        assertEquals(response, Json.fromJson(json, TokenResponse.class));
    }
}
