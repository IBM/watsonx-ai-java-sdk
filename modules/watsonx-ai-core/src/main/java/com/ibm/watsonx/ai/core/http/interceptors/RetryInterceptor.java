/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.core.http.interceptors;

import static com.ibm.watsonx.ai.core.http.BaseHttpClient.REQUEST_ID_HEADER;
import static java.util.Objects.nonNull;
import static java.util.Objects.requireNonNull;
import static java.util.Objects.requireNonNullElse;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandler;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.function.ToIntBiFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.ibm.watsonx.ai.core.RetryConfig;
import com.ibm.watsonx.ai.core.exception.AuthenticationTokenExpiredException;
import com.ibm.watsonx.ai.core.exception.WatsonxException;
import com.ibm.watsonx.ai.core.exception.model.WatsonxError;
import com.ibm.watsonx.ai.core.http.AsyncHttpInterceptor;
import com.ibm.watsonx.ai.core.http.SyncHttpInterceptor;
import com.ibm.watsonx.ai.core.provider.ExecutorProvider;

/**
 * An HTTP interceptor that performs automatic retries.
 */
public final class RetryInterceptor implements SyncHttpInterceptor, AsyncHttpInterceptor {
    private static final Logger logger = LoggerFactory.getLogger(RetryInterceptor.class);

    /**
     * Defines a retry condition, pairing an exception type with an optional predicate that further refines when a retry applies.
     *
     * @param clazz the exception type that triggers a retry
     * @param predicate an optional predicate to further evaluate retry eligibility
     */
    public record RetryOn(Class<? extends Throwable> clazz, Optional<Predicate<Throwable>> predicate) {}

    private final Duration retryInterval;
    private final Duration maxBackoff;
    private final List<RetryOn> retryOn;
    private final boolean exponentialBackoff;
    private final Integer maxRetries;
    private final ToIntBiFunction<HttpRequest, Throwable> requestRetryLimit;

    /**
     * Checks whether a {@link WatsonxException} is retryable due to an expired authentication token.
     */
    public static final RetryInterceptor ON_TOKEN_EXPIRED = RetryInterceptor.builder()
        .maxRetries(RetryConfig.tokenExpiredMaxRetries())
        .retryOn(
            WatsonxException.class,
            ex -> {
                var e = (WatsonxException) ex;
                boolean watsonxTokenExpired = ex instanceof AuthenticationTokenExpiredException;
                boolean cosTokenExpired = e.statusCode() == 403 && e.details().map(WatsonxError::errors).stream()
                    .flatMap(List::stream)
                    .anyMatch(err -> nonNull(err) && err.is(WatsonxError.Code.COS_ACCESS_DENIED));
                return watsonxTokenExpired || cosTokenExpired;
            }
        ).build();

    /**
     * A {@link RetryInterceptor} that retries requests when a {@link WatsonxException} is thrown with one of the following transient HTTP status
     * codes:
     * <ul>
     * <li><code>429</code> - Too Many Requests</li>
     * <li><code>502</code> - Bad Gateway</li>
     * <li><code>503</code> - Service Unavailable</li>
     * <li><code>504</code> - Gateway Timeout</li>
     * <li><code>520</code> - Unknown Error</li>
     * </ul>
     * Read requests ({@code GET} and {@code HEAD}) also retry {@code 500}, {@code 521} and {@code 524} up to three times.
     */
    public static final RetryInterceptor ON_RETRYABLE_STATUS_CODES = new RetryInterceptor(RetryInterceptor.builder()
        .maxRetries(RetryConfig.statusCodesMaxRetries())
        .exponentialBackoff(RetryConfig.statusCodesExponentialBackoffEnabled())
        .retryInterval(RetryConfig.statusCodesInitialRetryInterval())
        .retryOn(
            WatsonxException.class,
            ex -> switch(((WatsonxException) ex).statusCode()) {
                case 429, 500, 502, 503, 504, 520, 521, 524 -> true;
                default -> false;
            }),
        Duration.ofSeconds(8), (request, ex) -> switch(((WatsonxException) ex).statusCode()) {
            case 500, 521, 524 -> "GET".equals(request.method()) || "HEAD".equals(request.method()) ? 3 : 0;
            default -> Integer.MAX_VALUE;
        });

    /**
     * Creates a new {@code RetryInterceptor} using the provided builder.
     *
     * @param builder the builder instance
     */
    private RetryInterceptor(Builder builder) {
        this(builder, null, null);
    }

    private RetryInterceptor(Builder builder, Duration maxBackoff, ToIntBiFunction<HttpRequest, Throwable> requestRetryLimit) {
        requireNonNull(builder);
        var initialDelay = requireNonNullElse(builder.retryInterval, Duration.ZERO);
        retryInterval = maxBackoff != null && builder.exponentialBackoff && initialDelay.compareTo(maxBackoff) > 0 ? maxBackoff : initialDelay;
        this.maxBackoff = maxBackoff;
        this.requestRetryLimit = requestRetryLimit;
        maxRetries = requireNonNullElse(builder.maxRetries, 1);
        retryOn = List.copyOf(requireNonNull(builder.retryOn, "At least one exception must be specified"));
        exponentialBackoff = builder.exponentialBackoff;
        if (exponentialBackoff && retryInterval.isZero())
            throw new IllegalArgumentException("Retry interval must be positive when exponential backoff is enabled");
    }

    private boolean canRetry(HttpRequest request, Throwable cause, int attempt) {
        return attempt < maxRetries
            && retryOn.stream().anyMatch(retry -> retry.clazz().isInstance(cause) && retry.predicate().map(p -> p.test(cause)).orElse(true))
            && (requestRetryLimit == null || attempt < requestRetryLimit.applyAsInt(request, cause));
    }

    private Duration nextDelay(Duration current) {
        if (!exponentialBackoff)
            return current;
        if (maxBackoff != null && current.compareTo(maxBackoff.dividedBy(2)) >= 0)
            return maxBackoff;
        return current.multipliedBy(2);
    }

    @Override
    public <T> HttpResponse<T> intercept(HttpRequest request, BodyHandler<T> bodyHandler, int index, Chain chain)
        throws WatsonxException, IOException, InterruptedException {

        Throwable exception = null;

        String requestId = request.headers()
            .firstValue(REQUEST_ID_HEADER)
            .orElseThrow(); // This should never happen. The SyncHttpClient and AsyncHttpClient add this header if it is not present.

        Duration timeout = retryInterval;

        int attempt = 0;
        while (true) {
            chain.checkDeadline();

            try {

                if (attempt > 0) {
                    logger.debug("Retrying request \"{}\" ({}/{}) after failure: {}", requestId, attempt, maxRetries,
                        exception.getClass().getSimpleName());
                }

                if (attempt > 0 && !timeout.isZero()) {
                    logger.debug("Retry request \"{}\" after {} ms", requestId, timeout.toMillis());
                    chain.pause(timeout);
                }

                return chain.proceed(request, bodyHandler);

            } catch (InterruptedException e) {
                throw e;
            } catch (Exception e) {
                exception = e;

                // Not retryable, or retries exhausted: propagate the original exception so callers keep
                // the typed error (e.g. WatsonxException with its status code), consistently with the async path.
                if (!canRetry(request, e, attempt))
                    throw e;

                if (attempt > 0)
                    timeout = nextDelay(timeout);
                chain.resetToIndex(index + 1);
                attempt++;
            }
        }
    }

    @Override
    public <T> CompletableFuture<HttpResponse<T>> intercept(HttpRequest request, BodyHandler<T> bodyHandler, int index, AsyncChain chain) {
        var execution = new AsyncRetry<>(request, bodyHandler, index, chain);
        chain.onCancellation(() -> execution.response.cancel(true));
        execution.execute(0, retryInterval);
        return execution.response;
    }

    private final class AsyncRetry<T> {
        private final HttpRequest request;
        private final BodyHandler<T> bodyHandler;
        private final int index;
        private final AsyncChain chain;
        private final Executor executor = ExecutorProvider.ioExecutor();
        private final CompletableFuture<HttpResponse<T>> response = new CompletableFuture<>();
        private final Set<CompletableFuture<?>> pending = ConcurrentHashMap.newKeySet();

        private AsyncRetry(HttpRequest request, BodyHandler<T> bodyHandler, int index, AsyncChain chain) {
            this.request = request;
            this.bodyHandler = bodyHandler;
            this.index = index;
            this.chain = chain;
            response.whenComplete((result, error) -> {
                if (response.isCancelled())
                    pending.forEach(task -> task.cancel(true));
            });
        }

        private void execute(int attempt, Duration timeout) {
            if (response.isDone())
                return;

            try {
                var current = track(chain.proceed(request, bodyHandler));
                watch(current.handle((result, error) -> {
                    if (!response.isDone()) {
                        if (error == null)
                            response.complete(result);
                        else
                            watch(CompletableFuture.runAsync(() -> {
                                if (!response.isDone())
                                    retry(attempt, timeout, unwrap(error));
                            }, executor));
                    }
                    return null;
                }));
            } catch (Exception error) {
                response.completeExceptionally(error);
            }
        }

        private void retry(int attempt, Duration timeout, Throwable cause) {
            if (cause instanceof CancellationException) {
                response.cancel(false);
                return;
            }

            String requestId = request.headers().firstValue(REQUEST_ID_HEADER).orElseThrow();
            if (!canRetry(request, cause, attempt)) {
                if (attempt >= maxRetries)
                    logger.debug("Max retries ({}) reached for request \"{}\"", maxRetries, requestId);
                response.completeExceptionally(cause);
                return;
            }

            Duration nextTimeout = nextDelay(timeout);
            if (!timeout.isZero())
                logger.debug("Retry request \"{}\" after {} ms", requestId, timeout.toMillis());

            var delay = track(new CompletableFuture<Void>());
            watch(delay.thenRunAsync(() -> {
                if (!response.isDone()) {
                    logger.debug("Retrying request \"{}\" ({}/{}) after failure: {}", requestId, attempt + 1, maxRetries,
                        cause.getClass().getSimpleName());
                    chain.resetToIndex(index + 1);
                    execute(attempt + 1, nextTimeout);
                }
            }, executor));
            // Complete only the delay on the timer thread. Dispatch through thenRunAsync so an executor rejection completes the request.
            delay.completeAsync(() -> null, CompletableFuture.delayedExecutor(timeout.toMillis(), TimeUnit.MILLISECONDS, Runnable::run));
        }

        private <U> CompletableFuture<U> track(CompletableFuture<U> task) {
            pending.add(task);
            task.whenComplete((result, error) -> pending.remove(task));
            if (response.isCancelled())
                task.cancel(true);
            return task;
        }

        private void watch(CompletableFuture<?> task) {
            track(task).whenComplete((result, error) -> {
                if (error != null)
                    response.completeExceptionally(unwrap(error));
            });
        }

        private Throwable unwrap(Throwable error) {
            while ((error instanceof CompletionException || error instanceof ExecutionException) && error.getCause() != null)
                error = error.getCause();
            return error;
        }
    }

    /**
     * Returns the configured retry conditions.
     *
     * @return the list of {@link RetryOn} conditions
     */
    public List<RetryOn> retryOn() {
        return retryOn;
    }

    /**
     * Returns the maximum number of retry attempts.
     *
     * @return the maximum number of retries
     */
    public int maxRetries() {
        return maxRetries;
    }

    /**
     * Returns the delay between retry attempts.
     *
     * @return the retry interval
     */
    public Duration retryInterval() {
        return retryInterval;
    }

    /**
     * Returns whether exponential backoff is enabled between retries.
     *
     * @return {@code true} if exponential backoff is enabled, {@code false} otherwise
     */
    public boolean exponentialBackoff() {
        return exponentialBackoff;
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
     * Builder for {@link RetryInterceptor}.
     */
    public static class Builder {
        private Duration retryInterval;
        private Integer maxRetries;
        private List<RetryOn> retryOn;
        private boolean exponentialBackoff = false;

        private Builder() {}

        /**
         * Sets the delay between retry attempts.
         *
         * @param retryInterval the duration to wait between retries.
         * @return {@code Builder} instance for method chaining.
         */
        public Builder retryInterval(Duration retryInterval) {
            this.retryInterval = retryInterval;
            return this;
        }

        /**
         * Sets the maximum number of retry attempts.
         *
         * @param maxRetries the number of retries.
         * @return {@code Builder} instance for method chaining.
         */
        public Builder maxRetries(Integer maxRetries) {
            this.maxRetries = maxRetries;
            return this;
        }

        /**
         * Adds a retry condition based on exception class.
         *
         * @param clazz the exception type to retry on.
         * @return {@code Builder} instance for method chaining.
         */
        public Builder retryOn(Class<? extends Throwable> clazz) {
            retryOn(clazz, null);
            return this;
        }

        /**
         * Adds a retry condition based on exception class and optional predicate.
         *
         * @param clazz the exception type to retry on.
         * @param predicate optional predicate to evaluate retry eligibility.
         * @return {@code Builder} instance for method chaining.
         */
        public Builder retryOn(Class<? extends Throwable> clazz, Predicate<Throwable> predicate) {
            requireNonNull(clazz);
            retryOn = requireNonNullElse(retryOn, new ArrayList<>());
            retryOn.add(new RetryOn(clazz, Optional.ofNullable(predicate)));
            return this;
        }

        /**
         * Whether to use exponential backoff in retries or not
         *
         * @param enable whether to enable exponential backoff.
         * @return {@code Builder} instance for method chaining.
         */
        public Builder exponentialBackoff(boolean enable) {
            exponentialBackoff = enable;
            return this;
        }

        /**
         * Builds a new {@code RetryInterceptor} with the configured parameters.
         *
         * @return a new {@code RetryInterceptor} instance.
         */
        public RetryInterceptor build() {
            return new RetryInterceptor(this);
        }
    }
}
