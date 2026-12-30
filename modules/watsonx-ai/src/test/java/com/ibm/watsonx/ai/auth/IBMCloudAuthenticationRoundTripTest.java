/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import com.ibm.watsonx.ai.core.Json;
import com.ibm.watsonx.ai.core.auth.ibmcloud.TokenResponse;

public class IBMCloudAuthenticationRoundTripTest {

    @Test
    void should_round_trip_the_iam_token_response() {
        var response = new TokenResponse("example-access", "example-refresh", "Bearer", 3600, 1735689600, "ibm openid");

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
