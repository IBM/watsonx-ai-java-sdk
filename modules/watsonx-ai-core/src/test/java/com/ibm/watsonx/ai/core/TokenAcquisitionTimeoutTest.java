/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.condition.DisabledInNativeImage;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import com.ibm.watsonx.ai.core.auth.Authenticator;
import com.ibm.watsonx.ai.core.auth.cp4d.AuthMode;
import com.ibm.watsonx.ai.core.auth.cp4d.CP4DAuthenticator;
import com.ibm.watsonx.ai.core.auth.ibmcloud.IBMCloudAuthenticator;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

@DisabledInNativeImage
class TokenAcquisitionTimeoutTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(2);

    @ParameterizedTest
    @EnumSource(Backend.class)
    void should_expire_and_retry_when_the_token_body_stalls_after_headers(Backend backend) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var workers = Executors.newCachedThreadPool();
        var bodyStarted = new CountDownLatch(1);
        var releaseFirst = new CountDownLatch(1);
        var attempts = new AtomicInteger();
        server.setExecutor(workers);
        server.createContext("/idprovider/v1/auth/identitytoken", exchange -> respond(exchange, iamToken("identity")));
        var path = switch(backend) {
            case IBM_CLOUD -> "/identity/token";
            case CP4D_LEGACY -> "/icp4d-api/v1/authorize";
            case CP4D_IAM -> "/v1/preauth/validateAuth";
        };
        server.createContext(path, exchange -> {
            if (attempts.incrementAndGet() == 1) {
                exchange.getRequestBody().readAllBytes();
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, 0);
                try (var body = exchange.getResponseBody()) {
                    body.write('{');
                    body.flush();
                    bodyStarted.countDown();
                    releaseFirst.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            } else {
                var token = backend == Backend.IBM_CLOUD ? iamToken("fresh") : "{\"token\":\"fresh\"}";
                respond(exchange, token);
            }
        });
        server.start();

        try {
            var url = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
            var authenticator = authenticator(backend, url);
            var first = authenticator.tokenAsync();
            var second = authenticator.tokenAsync();
            assertTrue(bodyStarted.await(5, TimeUnit.SECONDS));
            assertInstanceOf(HttpTimeoutException.class, assertThrows(ExecutionException.class, () -> first.get(5, TimeUnit.SECONDS)).getCause());
            assertInstanceOf(HttpTimeoutException.class, assertThrows(ExecutionException.class, () -> second.get(5, TimeUnit.SECONDS)).getCause());

            assertEquals("fresh", authenticator.token());
            assertEquals("fresh", authenticator.tokenAsync().get(5, TimeUnit.SECONDS));
            assertEquals(2, attempts.get());
        } finally {
            releaseFirst.countDown();
            server.stop(0);
            workers.shutdownNow();
        }
    }

    private static Authenticator authenticator(Backend backend, URI url) {
        var client = HttpClient.newHttpClient();
        if (backend == Backend.IBM_CLOUD)
            return IBMCloudAuthenticator.builder().baseUrl(url).apiKey("test").httpClient(client).timeout(TIMEOUT).build();
        return CP4DAuthenticator.builder().baseUrl(url).username("test").password("test").httpClient(client).timeout(TIMEOUT)
            .authMode(backend == Backend.CP4D_IAM ? AuthMode.IAM : AuthMode.LEGACY).build();
    }

    private static String iamToken(String token) {
        return "{\"access_token\":\"%s\",\"expires_in\":300,\"expiration\":%d}".formatted(token, Instant.now().plusSeconds(300).getEpochSecond());
    }

    private static void respond(HttpExchange exchange, String json) throws IOException {
        exchange.getRequestBody().readAllBytes();
        var bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (var body = exchange.getResponseBody()) {
            body.write(bytes);
        }
    }

    private enum Backend {
        IBM_CLOUD,
        CP4D_LEGACY,
        CP4D_IAM
    }
}
