/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.core.factory;

import static java.util.Objects.nonNull;
import static java.util.Objects.requireNonNull;
import java.net.http.HttpClient;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;
import com.ibm.watsonx.ai.core.auth.Authenticator;
import com.ibm.watsonx.ai.core.http.AsyncHttpClient;
import com.ibm.watsonx.ai.core.http.SyncHttpClient;
import com.ibm.watsonx.ai.core.http.interceptors.AuthenticationInterceptor;
import com.ibm.watsonx.ai.core.http.interceptors.LoggerInterceptor;
import com.ibm.watsonx.ai.core.http.interceptors.LoggerInterceptor.LogMode;
import com.ibm.watsonx.ai.core.http.interceptors.RetryInterceptor;
import com.ibm.watsonx.ai.core.http.logging.HttpRequestLogger;
import com.ibm.watsonx.ai.core.http.logging.HttpResponseLogger;

/**
 * Factory class for creating configured {@link SyncHttpClient} and {@link AsyncHttpClient} instances.
 * <p>
 * This class centralizes the setup of HTTP clients with the standard interceptors used by watsonx.ai:
 * <ul>
 * <li>{@link RetryInterceptor#ON_TOKEN_EXPIRED} – retry on expired authentication tokens</li>
 * <li>{@link RetryInterceptor#ON_RETRYABLE_STATUS_CODES} – retry on retryable status codes (5xx, etc.)</li>
 * <li>{@link AuthenticationInterceptor} – attach an IAM or custom {@link Authenticator}</li>
 * <li>{@link LoggerInterceptor} – optional request/response logging</li>
 * </ul>
 */
public final class HttpClientFactory {

    private static final String HTTP_READ_TIMEOUT_ENV = "WATSONX_HTTP_READ_TIMEOUT_MS";
    private static final long DEFAULT_READ_TIMEOUT_MILLIS = 1_800_000;
    private static final long READ_TIMEOUT_MILLIS = readTimeoutMillis(System.getenv(HTTP_READ_TIMEOUT_ENV));

    private HttpClientFactory() {}

    /**
     * Creates and configures a new {@link SyncHttpClient} with standard interceptors.
     *
     * @param authenticator {@link Authenticator} used to attach a bearer token
     * @param httpClient the underlying {@link HttpClient} to use
     * @param logMode Indicate whether logging should be enabled
     * @return {@link SyncHttpClient} instance
     */
    public static SyncHttpClient createSync(Authenticator authenticator, HttpClient httpClient, LogMode logMode) {
        return createSync(authenticator, httpClient, logMode, null, Level.INFO, null, Level.INFO);
    }

    /**
     * Creates and configures a new {@link SyncHttpClient} with standard interceptors and custom loggers.
     *
     * @param authenticator {@link Authenticator} used to attach a bearer token
     * @param httpClient the underlying {@link HttpClient} to use
     * @param logMode Indicate whether logging should be enabled
     * @param requestLogger the custom request logger, or {@code null} to use the default SLF4J behavior
     * @param requestLogLevel the level that enables {@code requestLogger}
     * @param responseLogger the custom response logger, or {@code null} to use the default SLF4J behavior
     * @param responseLogLevel the level that enables {@code responseLogger}
     * @return {@link SyncHttpClient} instance
     */
    public static SyncHttpClient createSync(Authenticator authenticator, HttpClient httpClient, LogMode logMode,
        HttpRequestLogger requestLogger, Level requestLogLevel, HttpResponseLogger responseLogger, Level responseLogLevel) {

        requireNonNull(httpClient);
        var builder = SyncHttpClient.builder().httpClient(httpClient).readTimeoutMillis(READ_TIMEOUT_MILLIS);

        builder.interceptor(RetryInterceptor.ON_TOKEN_EXPIRED);

        if (nonNull(authenticator)) {
            builder.interceptor(new AuthenticationInterceptor(authenticator));
        }

        builder.interceptor(RetryInterceptor.ON_RETRYABLE_STATUS_CODES);

        if (nonNull(logMode) && logMode != LogMode.DISABLED) {
            builder.interceptor(new LoggerInterceptor(logMode, requestLogger, requestLogLevel, responseLogger, responseLogLevel));
        }

        return builder.build();
    }

    /**
     * Creates and configures a new {@link AsyncHttpClient} with standard interceptors.
     *
     * @param authenticator {@link Authenticator} used to attach a bearer token
     * @param httpClient the underlying {@link HttpClient} to use
     * @param logMode Indicate whether logging should be enabled
     * @return {@link AsyncHttpClient} instance
     */
    public static AsyncHttpClient createAsync(Authenticator authenticator, HttpClient httpClient, LogMode logMode) {
        return createAsync(authenticator, httpClient, logMode, null, Level.INFO, null, Level.INFO);
    }

    /**
     * Creates and configures a new {@link AsyncHttpClient} with standard interceptors and custom loggers.
     *
     * @param authenticator {@link Authenticator} used to attach a bearer token
     * @param httpClient the underlying {@link HttpClient} to use
     * @param logMode Indicate whether logging should be enabled
     * @param requestLogger the custom request logger, or {@code null} to use the default SLF4J behavior
     * @param requestLogLevel the level that enables {@code requestLogger}
     * @param responseLogger the custom response logger, or {@code null} to use the default SLF4J behavior
     * @param responseLogLevel the level that enables {@code responseLogger}
     * @return {@link AsyncHttpClient} instance
     */
    public static AsyncHttpClient createAsync(Authenticator authenticator, HttpClient httpClient, LogMode logMode,
        HttpRequestLogger requestLogger, Level requestLogLevel, HttpResponseLogger responseLogger, Level responseLogLevel) {

        requireNonNull(httpClient);
        var builder = AsyncHttpClient.builder().httpClient(httpClient).readTimeoutMillis(READ_TIMEOUT_MILLIS);

        builder.interceptor(RetryInterceptor.ON_TOKEN_EXPIRED);

        if (nonNull(authenticator)) {
            builder.interceptor(new AuthenticationInterceptor(authenticator));
        }

        builder.interceptor(RetryInterceptor.ON_RETRYABLE_STATUS_CODES);

        if (nonNull(logMode) && logMode != LogMode.DISABLED) {
            builder.interceptor(new LoggerInterceptor(logMode, requestLogger, requestLogLevel, responseLogger, responseLogLevel));
        }

        return builder.build();
    }

    static long readTimeoutMillis(String value) {
        if (nonNull(value)) {
            try {
                var millis = Long.parseLong(value.strip());
                if (millis >= 0)
                    return millis;
            } catch (NumberFormatException ignored) {
                // Invalid or overflowing values fall back to the SDK default.
            }
            LoggerFactory.getLogger(HttpClientFactory.class).warn("Ignoring invalid {}. Using the default HTTP read timeout of {} ms.",
                HTTP_READ_TIMEOUT_ENV, DEFAULT_READ_TIMEOUT_MILLIS);
        }
        return DEFAULT_READ_TIMEOUT_MILLIS;
    }
}
