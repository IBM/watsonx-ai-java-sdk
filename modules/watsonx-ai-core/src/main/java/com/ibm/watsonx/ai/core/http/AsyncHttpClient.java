/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.core.http;

import static java.util.Objects.isNull;
import static java.util.Objects.requireNonNull;
import static java.util.Objects.requireNonNullElse;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandler;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpResponse.BodySubscribers;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.ibm.watsonx.ai.core.internal.CancellableFutures.CancellableFuture;

/**
 * Asynchronous HTTP client.
 *
 * @see AsyncHttpInterceptor
 * @see HttpClient
 */
public final class AsyncHttpClient extends BaseHttpClient {

    private static final Logger logger = LoggerFactory.getLogger(AsyncHttpClient.class);

    final List<AsyncHttpInterceptor> interceptors;
    private final long readTimeoutMillis;

    /**
     * Constructs an {@code AsyncHttpClient} with the given underlying {@link HttpClient} and interceptors.
     *
     * @param httpClient the HTTP client to use, if {@code null}, a default client is used
     * @param interceptors a list of asynchronous HTTP interceptors
     */
    AsyncHttpClient(HttpClient httpClient, List<AsyncHttpInterceptor> interceptors) {
        this(httpClient, interceptors, 0);
    }

    private AsyncHttpClient(HttpClient httpClient, List<AsyncHttpInterceptor> interceptors, long readTimeoutMillis) {
        super(requireNonNull(httpClient, "The HTTP client cannot be null"));
        this.interceptors = (interceptors == null) ? List.of() : List.copyOf(interceptors);
        this.readTimeoutMillis = readTimeoutMillis;
    }

    /**
     * Constructs an AsyncHttpClient instance using the provided builder.
     *
     * @param builder the builder instance
     */
    private AsyncHttpClient(Builder builder) {
        this(builder.httpClient, builder.interceptors, builder.readTimeoutMillis);
    }

    /**
     * Sends an asynchronous HTTP request.
     * <p>
     * Cancelling the returned future cancels the active HTTP attempt and pending retries. If authentication is still in progress, no HTTP attempt
     * starts after it completes. Shared token acquisition is allowed to complete for other requests.
     *
     * @param request the HTTP request to send
     * @param handler the body handler for the response
     * @param <T> the type of the response body
     * @return a {@link CompletableFuture} of the HTTP response
     */
    public <T> CompletableFuture<HttpResponse<T>> send(HttpRequest request, BodyHandler<T> handler) {
        var chain = new InterceptorChain(delegate, interceptors, readTimeoutMillis);
        var response = new CancellableFuture<HttpResponse<T>>();
        response.onCancellation(chain::cancel);
        chain.proceed(addRequestIdHeaderIfNotPresent(request), handler).whenComplete((result, error) -> {
            if (error == null)
                response.complete(result);
            else
                response.completeExceptionally(error);
        });
        return response;
    }

    /**
     * Returns a new {@link Builder} instance.
     *
     * @return {@link Builder} instance.
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Internal chain implementation used to process interceptors in order.
     */
    private final static class InterceptorChain implements AsyncHttpInterceptor.AsyncChain {
        private final HttpClient httpClient;
        private final List<AsyncHttpInterceptor> interceptors;
        private final long readTimeoutMillis;
        private final CompletableFuture<Void> cancellation = new CompletableFuture<>();
        private int index = 0;

        InterceptorChain(HttpClient httpClient, List<AsyncHttpInterceptor> interceptors, long readTimeoutMillis) {
            this.httpClient = httpClient;
            this.interceptors = interceptors;
            this.readTimeoutMillis = readTimeoutMillis;
        }

        @Override
        public <T> CompletableFuture<HttpResponse<T>> proceed(HttpRequest request, BodyHandler<T> handler) {
            if (cancellation.isDone())
                return CompletableFuture.failedFuture(new CancellationException());

            try {
                if (index < interceptors.size()) {
                    int current = index++;
                    return interceptors.get(current).intercept(request, handler, current, this);
                }

                BodyHandler<T> responseHandler = responseInfo -> {

                    int statusCode = responseInfo.statusCode();
                    if (statusCode >= 200 && statusCode < 300) {
                        return handler.apply(responseInfo);
                    }

                    return BodySubscribers.mapping(
                        BodyHandlers.ofString().apply(responseInfo),
                        body -> {
                            throw HttpErrorMapper.toException(statusCode, responseInfo.headers(), body);
                        }
                    );
                };
                var timedBody = readTimeoutMillis > 0 ? new ReadTimeoutBodyHandler<>(responseHandler, readTimeoutMillis) : null;
                var attempt = httpClient.sendAsync(request, requireNonNullElse(timedBody, responseHandler));
                if (isNull(timedBody)) {
                    onCancellation(() -> attempt.cancel(true));
                } else {
                    onCancellation(() -> {
                        try {
                            attempt.cancel(true);
                        } finally {
                            timedBody.cancel();
                        }
                    });
                    attempt.whenComplete((result, error) -> {
                        if (error != null)
                            timedBody.cancel();
                    });
                }
                return attempt;
            } catch (Exception e) {
                return CompletableFuture.failedFuture(e);
            }
        }

        @Override
        public void resetToIndex(int index) {
            this.index = index;
        }

        @Override
        public void onCancellation(Runnable action) {
            cancellation.thenRun(requireNonNull(action)).whenComplete((result, error) -> {
                if (error != null)
                    logger.warn("Cancellation cleanup failed", error);
            });
        }

        private void cancel() {
            cancellation.complete(null);
        }
    }

    /**
     * Builder for {@link AsyncHttpClient}.
     */
    public final static class Builder {

        private HttpClient httpClient;
        private List<AsyncHttpInterceptor> interceptors;
        private long readTimeoutMillis;

        private Builder() {}

        /**
         * Sets the {@link HttpClient}.
         *
         * @param httpClient the HTTP client instance
         * @return {@code Builder} instance for method chaining
         */
        public Builder httpClient(HttpClient httpClient) {
            this.httpClient = httpClient;
            return this;
        }

        /**
         * Sets the response body idle timeout.
         *
         * @param readTimeoutMillis the timeout in milliseconds, or zero to disable it
         * @return this builder
         */
        public Builder readTimeoutMillis(long readTimeoutMillis) {
            if (readTimeoutMillis < 0)
                throw new IllegalArgumentException("The HTTP read timeout cannot be negative");
            this.readTimeoutMillis = readTimeoutMillis;
            return this;
        }

        /**
         * Adds a single {@link AsyncHttpInterceptor}.
         *
         * @param interceptor the interceptor to add
         * @return {@code Builder} instance for method chaining
         */
        public Builder interceptor(AsyncHttpInterceptor interceptor) {
            requireNonNull(interceptor, "The interceptor cannot be null");
            interceptors = requireNonNullElse(interceptors, new ArrayList<>());
            interceptors.add(interceptor);
            return this;
        }

        /**
         * Sets the list of {@link AsyncHttpInterceptor}s.
         *
         * @param interceptors the list of interceptors
         * @return {@code Builder} instance for method chaining
         */
        public Builder interceptors(List<AsyncHttpInterceptor> interceptors) {
            this.interceptors = isNull(interceptors) ? null : new ArrayList<>(interceptors);
            return this;
        }

        /**
         * Builds a new {@link AsyncHttpClient} instance.
         *
         * @return {@link AsyncHttpClient} instance
         */
        public AsyncHttpClient build() {
            return new AsyncHttpClient(this);
        }
    }
}
