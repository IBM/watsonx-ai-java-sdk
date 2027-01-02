/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.core.provider;

import static java.util.Objects.isNull;
import static java.util.Objects.nonNull;
import java.net.http.HttpClient;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.concurrent.locks.ReentrantLock;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * Provides instances of {@link HttpClient}.
 */
public final class HttpClientProvider {

    private static final ReentrantLock CLIENT_LOCK = new ReentrantLock();
    private static volatile HttpClient secureClient;
    private static volatile HttpClient insecureClient;

    private HttpClientProvider() {}

    /**
     * Returns an HttpClient instance with configurable SSL verification.
     *
     * @param verifySsl if {@code true}, SSL certificates are validated; if {@code false}, all certificates are accepted (insecure)
     * @return HttpClient instance
     */
    public static HttpClient httpClient(boolean verifySsl) {
        var client = verifySsl ? secureClient : insecureClient;
        if (nonNull(client))
            return client;

        // An executor SPI may run custom initialization. Resolve it before acquiring the client lock.
        var executor = ExecutorProvider.ioExecutor();
        CLIENT_LOCK.lock();
        try {
            client = verifySsl ? secureClient : insecureClient;
            if (isNull(client)) {
                var builder = HttpClient.newBuilder().executor(executor).connectTimeout(Duration.ofSeconds(10));
                if (!verifySsl)
                    builder.sslContext(createInsecureSslContext());

                client = builder.build();
                if (verifySsl)
                    secureClient = client;
                else
                    insecureClient = client;
            }
            return client;
        } finally {
            CLIENT_LOCK.unlock();
        }
    }

    /**
     * Creates an {@link SSLContext} that trusts all SSL/TLS certificates without validation.
     *
     * @return an {@link SSLContext} configured to accept all certificates
     */
    private static SSLContext createInsecureSslContext() {
        try {
            TrustManager[] trustAllCerts = new TrustManager[] {
                    new X509TrustManager() {
                        public X509Certificate[] getAcceptedIssuers() {
                            return new X509Certificate[0];
                        }

                        public void checkClientTrusted(X509Certificate[] certs, String authType) {}

                        public void checkServerTrusted(X509Certificate[] certs, String authType) {}
                    }
            };

            SSLContext sslContext = SSLContext.getInstance("TLS");
            sslContext.init(null, trustAllCerts, new SecureRandom());
            return sslContext;
        } catch (Exception e) {
            throw new RuntimeException("Failed to create insecure SSL context", e);
        }
    }
}
