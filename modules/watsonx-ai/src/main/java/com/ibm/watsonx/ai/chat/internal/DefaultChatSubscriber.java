/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.chat.internal;

import static java.util.Objects.nonNull;
import static java.util.Objects.requireNonNull;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.Flow.Subscription;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import com.ibm.watsonx.ai.chat.ChatResponse;
import com.ibm.watsonx.ai.chat.SseEventProcessor;
import com.ibm.watsonx.ai.chat.SseEventProcessor.ProcessResult;
import com.ibm.watsonx.ai.chat.decorator.ChatHandlerDecorator;
import com.ibm.watsonx.ai.chat.exception.ModerationException;
import com.ibm.watsonx.ai.chat.model.CompletedToolCall;
import com.ibm.watsonx.ai.chat.streaming.ChatSubscriber;
import com.ibm.watsonx.ai.core.provider.ExecutorProvider;

/**
 * Default implementation of {@link ChatSubscriber}.
 */
public class DefaultChatSubscriber extends ChatSubscriber {

    /** Arbitrates completion between the end marker, EOF and transport failures. */
    private final AtomicBoolean terminalSignalReceived = new AtomicBoolean();

    private final CompletableFuture<Void> transportStopRequested = new CompletableFuture<>();

    private Supplier<CompletionStage<Void>> endMarkerCompletion = () -> CompletableFuture.completedFuture(null);

    /**
     * The same handler as {@link #handler}, typed to expose callback cancellation and {@code awaitCallbacks}.
     */
    private final ChatHandlerDecorator<?> decorator;

    /**
     * The subscription of the body stream, set once {@code onSubscribe} fires and read by {@link #cancelStream()}.
     */
    private final AtomicReference<Flow.Subscription> subscriptionRef = new AtomicReference<>();

    /**
     * Creates a new DefaultChatSubscriber.
     *
     * @param processor the stream processor that parses SSE chunks
     * @param handler the decorated handler that executes user callbacks
     */
    public DefaultChatSubscriber(SseEventProcessor processor, ChatHandlerDecorator<?> handler) {
        super(processor, handler);
        this.decorator = handler;
    }

    /**
     * Stops the stream: no further callback is delivered to the handler and the body subscription is cancelled.
     * <p>
     * Safe to call from any thread, before the subscription is established, and more than once.
     */
    public void cancelStream() {
        decorator.cancel();
        cancelSubscription();
    }

    private void cancelSubscription() {
        var subscription = subscriptionRef.getAndSet(null);
        if (nonNull(subscription))
            subscription.cancel();
    }

    /**
     * Returns whether the stream has been cancelled.
     *
     * @return {@code true} if {@link #cancelStream()} has been called
     */
    public boolean isCancelled() {
        return decorator.isCancelled();
    }

    @Override
    public CompletableFuture<ChatResponse> onComplete() {
        if (isCancelled())
            return CompletableFuture.completedFuture(null);

        dispatch(processor.completePendingToolCalls());
        return awaitCallbacks()
            .thenComposeAsync(completeToolCalls -> {
                var builtResponse = processor.buildResponse();

                if (builtResponse.isBlockedByModeration())
                    return CompletableFuture.failedFuture(new ModerationException(builtResponse.moderations()));

                ChatResponse response = decorator.normalize(builtResponse);

                if (nonNull(completeToolCalls) && !completeToolCalls.isEmpty()) {
                    var choices = response.choices().stream()
                        .map(choice -> {
                            if (choice.message() == null || choice.message().toolCalls() == null)
                                return choice;
                            var tools = choice.message().toolCalls().stream()
                                .map(tool -> decorator.interceptedToolCall(choice.index(), tool))
                                .toList();
                            return choice.withResultMessage(choice.message().withToolCalls(tools));
                        }).toList();
                    response = response.toBuilder().choices(choices).build();
                }
                handler.onCompleteResponse(response);
                var completeResponse = response;
                return awaitCallbacks().thenApply(ignored -> completeResponse);
            }, ExecutorProvider.callbackExecutor());
    }

    @Override
    public CompletableFuture<Void> onError(Throwable throwable) {
        handler.onError(throwable);
        return awaitCallbacks().thenApply(v -> null);
    }

    /**
     * Creates a subscriber that listens to raw SSE messages from the chat stream.
     */
    public Flow.Subscriber<String> asFlowSubscriber(
        CompletableFuture<ChatResponse> response,
        boolean continueOnError) {
        return asFlowSubscriber(response, continueOnError, false);
    }

    /**
     * Creates a subscriber for an SSE endpoint that can end the stream using a {@code data: [DONE]} marker.
     */
    public Flow.Subscriber<String> asFlowSubscriber(
        CompletableFuture<ChatResponse> response,
        boolean continueOnError,
        boolean stopAtEndMarker) {
        decorator.onConsumerFailure(error -> {
            if (beginTermination()) {
                stopTransport();
                response.completeExceptionally(unwrap(error));
            }
        });

        return new Flow.Subscriber<String>() {
            private Flow.Subscription subscription;

            @Override
            public void onSubscribe(Subscription subscription) {
                this.subscription = subscription;
                subscriptionRef.set(subscription);

                if (isCancelled() || terminalSignalReceived.get()) {
                    cancelSubscription();
                    return;
                }

                this.subscription.request(1);
            }

            @Override
            public void onNext(String partialMessage) {
                if (isCancelled() || terminalSignalReceived.get())
                    return;

                try {
                    var result = processor.processChunk(partialMessage);
                    if (stopAtEndMarker && result.endMarker())
                        finishStream(result, true);
                    else if (!terminalSignalReceived.get())
                        dispatch(result);
                } catch (RuntimeException e) {
                    if (continueOnError) {
                        // Non-terminal error: report it and keep streaming (multiple errors may be reported).
                        DefaultChatSubscriber.this.onError(unwrap(e));
                    } else if (beginTermination()) {
                        stopTransport();
                        reportAndFail(response, e);
                    }
                } finally {
                    if (!terminalSignalReceived.get() && !isCancelled())
                        subscription.request(1);
                }
            }

            @Override
            public void onError(Throwable throwable) {
                if (beginTermination())
                    reportAndFail(response, throwable);
            }

            @Override
            public void onComplete() {
                finishStream(ProcessResult.empty(), false);
            }

            private void finishStream(ProcessResult result, boolean stopBeforeEof) {
                if (!beginTermination())
                    return;

                if (stopBeforeEof) {
                    CompletionStage<Void> pending;
                    try {
                        pending = requireNonNull(endMarkerCompletion.get());
                    } catch (RuntimeException logFailure) {
                        pending = CompletableFuture.completedFuture(null);
                    } finally {
                        stopTransport();
                    }
                    pending.whenComplete((ignored, logFailure) -> completeResponse(result));
                } else {
                    completeResponse(result);
                }
            }

            private void completeResponse(ProcessResult result) {
                try {
                    dispatch(result);
                    DefaultChatSubscriber.this.onComplete().whenComplete((chatResponse, error) -> {
                        if (nonNull(error))
                            reportAndFail(response, error);
                        else
                            response.complete(chatResponse);
                    });
                } catch (RuntimeException error) {
                    reportAndFail(response, error);
                }
            }
        };
    }

    /**
     * Registers the logging action to run when the SSE end marker is received. Register the action before subscribing to the HTTP body.
     *
     * @param action the action that flushes the end marker and returns a stage for the pending logs
     */
    public void beforeEndMarkerCompletion(Supplier<CompletionStage<Void>> action) {
        endMarkerCompletion = requireNonNull(action);
    }

    /**
     * Connects the HTTP send future so that it is cancelled when the stream stops early and its failure completes the response.
     *
     * @param httpFuture the future returned by the HTTP client
     * @param response the future returned to the caller
     */
    public void attach(CompletableFuture<?> httpFuture, CompletableFuture<ChatResponse> response) {
        onTransportStop(() -> httpFuture.cancel(true));
        httpFuture.exceptionally(error -> {
            onTransportError(error, response);
            return null;
        });
    }

    /**
     * Registers a cancellation action for the HTTP exchange when the stream ends before its body does.
     */
    public void onTransportStop(Runnable action) {
        transportStopRequested.thenRun(action);
    }

    /**
     * Delivers a failure from the HTTP send future if the subscriber has not already selected a terminal outcome.
     */
    public void onTransportError(Throwable error, CompletableFuture<ChatResponse> response) {
        if (beginTermination())
            reportAndFail(response, error);
    }

    private boolean beginTermination() {
        return !isCancelled() && terminalSignalReceived.compareAndSet(false, true);
    }

    private void stopTransport() {
        cancelSubscription();
        transportStopRequested.complete(null);
    }

    private void reportAndFail(CompletableFuture<ChatResponse> response, Throwable error) {
        var cause = unwrap(error);
        onError(cause).whenComplete((ignored, callbackError) -> response.completeExceptionally(cause));
    }

    private static Throwable unwrap(Throwable error) {
        while ((error instanceof CompletionException || error instanceof ExecutionException) && nonNull(error.getCause()))
            error = error.getCause();
        return error;
    }

    /**
     * Waits for all pending handler callbacks to complete.
     * <p>
     * This method delegates to {@link ChatHandlerDecorator#awaitCallbacks()} to ensure that:
     * <ul>
     * <li>All parallel tool call callbacks have finished executing</li>
     * <li>The sequential callback chain has completed</li>
     * </ul>
     *
     * @return a CompletableFuture that resolves to a list of all processed {@link CompletedToolCall} objects
     */
    private CompletableFuture<List<CompletedToolCall>> awaitCallbacks() {
        return decorator.awaitCallbacks();
    }

}
