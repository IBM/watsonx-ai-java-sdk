/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.chat.decorator;

import static java.util.Objects.isNull;
import static java.util.Objects.nonNull;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.ibm.watsonx.ai.chat.BaseChatRequest;
import com.ibm.watsonx.ai.chat.ChatHandler;
import com.ibm.watsonx.ai.chat.ChatResponse;
import com.ibm.watsonx.ai.chat.internal.ConsumerChatHandler;
import com.ibm.watsonx.ai.chat.interceptor.InterceptorContext;
import com.ibm.watsonx.ai.chat.interceptor.MessageInterceptor;
import com.ibm.watsonx.ai.chat.interceptor.PartialResponseInterceptor;
import com.ibm.watsonx.ai.chat.interceptor.ToolInterceptor;
import com.ibm.watsonx.ai.chat.model.CompletedToolCall;
import com.ibm.watsonx.ai.chat.model.PartialChatResponse;
import com.ibm.watsonx.ai.chat.model.PartialToolCall;
import com.ibm.watsonx.ai.chat.model.ToolCall;
import com.ibm.watsonx.ai.core.Json;
import com.ibm.watsonx.ai.core.provider.ExecutorProvider;

/**
 * A decorator implementation of {@link ChatHandler} that provides asynchronous callback management and tool call interception capabilities for chat
 * streaming operations.
 *
 * <p>
 * This class wraps a delegate {@link ChatHandler} and ensures that all callbacks are executed in a controlled manner:
 * <ul>
 * <li>Sequential delivery of every callback (partial responses, partial thinking, partial and complete tool calls, complete responses, errors), one
 * at a time and in the order they were emitted</li>
 * <li>Optional interception of partial responses, complete tool calls and the complete message, applied before they are delivered</li>
 * <li>Callback scheduling using {@link CompletableFuture}, so the emitting thread is never blocked by user code</li>
 * </ul>
 *
 * <b>Thread Safety</b>
 * <p>
 * This class is thread-safe and designed for concurrent use in streaming scenarios. Consecutive callbacks may run on different threads of the
 * callback executor, but never at the same time: each one is guaranteed to have returned before the next one starts, and to be visible to it.
 * <p>
 * Scheduling uses atomic operations and invokes user callbacks outside SDK monitors.
 *
 * @param <R> the concrete chat request type handled by the intercepted provider
 */
public class ChatHandlerDecorator<R extends BaseChatRequest> implements ChatHandler {
    private static final Logger logger = LoggerFactory.getLogger(ChatHandlerDecorator.class);

    /**
     * The underlying chat handler that receives the decorated callbacks.
     */
    private final ChatHandler delegate;

    /**
     * Context information passed to the tool interceptor for processing tool calls.
     */
    private final InterceptorContext<R> context;

    /**
     * Optional interceptor for modifying the complete message before it reaches the delegate.
     */
    private final MessageInterceptor<R> messageInterceptor;

    /**
     * Optional interceptor for modifying each partial response before it reaches the delegate.
     */
    private final PartialResponseInterceptor<R> partialResponseInterceptor;

    /**
     * Optional interceptor for modifying or validating tool calls before they reach the delegate.
     */
    private final ToolInterceptor<R> toolInterceptor;

    /**
     * The processed tool calls used to build the final response, in processing order.
     */
    private final List<ProcessedToolCall> processedToolCalls = new CopyOnWriteArrayList<>();

    private record ProcessedToolCall(CompletedToolCall original, CompletedToolCall normalized) {}

    /**
     * Tail of the chain of sequential callbacks: the future that completes once the last callback scheduled so far has been delivered.
     */
    private final AtomicReference<CompletableFuture<Void>> callbackChain =
        new AtomicReference<>(CompletableFuture.completedFuture(null));

    private final CompletableFuture<Throwable> consumerFailure;

    /**
     * Set once the streaming request has been cancelled, after which no callback is delivered to the delegate.
     */
    private final AtomicBoolean cancelled = new AtomicBoolean(false);

    /**
     * Constructs a new {@code ChatHandlerDecorator}.
     *
     * @param delegate the underlying chat handler to receive decorated callbacks
     * @param context the interceptor context for tool call processing
     * @param messageInterceptor optional interceptor for the complete message
     * @param partialResponseInterceptor optional interceptor for partial responses
     * @param toolInterceptor optional interceptor for tool calls
     */
    public ChatHandlerDecorator(ChatHandler delegate, InterceptorContext<R> context, MessageInterceptor<R> messageInterceptor,
        PartialResponseInterceptor<R> partialResponseInterceptor, ToolInterceptor<R> toolInterceptor) {
        this.delegate = delegate;
        this.context = context;
        this.messageInterceptor = messageInterceptor;
        this.partialResponseInterceptor = partialResponseInterceptor;
        this.toolInterceptor = toolInterceptor;
        this.consumerFailure = delegate instanceof ConsumerChatHandler ? new CompletableFuture<>() : null;
    }

    @Override
    public void onPartialResponse(String partialResponse, PartialChatResponse partialChatResponse) {
        scheduleCallback(() -> delegate.onPartialResponse(normalize(partialResponse), partialChatResponse));
    }

    @Override
    public void onCompleteResponse(ChatResponse completeResponse) {
        scheduleCallback(() -> delegate.onCompleteResponse(completeResponse));
    }

    @Override
    public void onError(Throwable error) {
        scheduleCallback(() -> safeOnError(error));
    }

    @Override
    public void onPartialThinking(String partialThinking, PartialChatResponse partialChatResponse) {
        scheduleCallback(() -> delegate.onPartialThinking(partialThinking, partialChatResponse));
    }

    @Override
    public void onPartialToolCall(PartialToolCall partialToolCall) {
        scheduleCallback(() -> delegate.onPartialToolCall(partialToolCall));
    }

    @Override
    public void onCompleteToolCall(CompletedToolCall completeToolCall) {
        scheduleCallback(() -> {
            var toolCallNormalized = normalize(completeToolCall);
            if (isNull(toolCallNormalized) || isNull(toolCallNormalized.toolCall()) || cancelled.get())
                return;

            processedToolCalls.add(new ProcessedToolCall(completeToolCall, toolCallNormalized));
            var function = toolCallNormalized.toolCall().function();
            if (isNull(toolInterceptor) || nonNull(function) && nonNull(function.name()) && !function.name().isBlank()
                && Json.isValidObjectOrEncodedObject(function.arguments()))
                delegate.onCompleteToolCall(toolCallNormalized);
        });
    }

    @Override
    public boolean failOnFirstError() {
        return delegate.failOnFirstError();
    }

    /**
     * Stops the delivery of every callback that has not started yet.
     * <p>
     * A callback already running is allowed to finish, but nothing further is handed to the delegate, including {@link ChatHandler#onError}. Safe to
     * call from any thread and idempotent.
     *
     * @return {@code true} if this call cancelled the delivery, {@code false} if it was already cancelled
     */
    public boolean cancel() {
        return cancelled.compareAndSet(false, true);
    }

    /**
     * Returns whether callback delivery has been cancelled.
     *
     * @return {@code true} if {@link #cancel()} has been called
     */
    public boolean isCancelled() {
        return cancelled.get();
    }

    /**
     * Registers an action for the first failure thrown by a streaming response consumer.
     *
     * @param action the action to invoke with the failure
     */
    public void onConsumerFailure(Consumer<Throwable> action) {
        if (nonNull(consumerFailure))
            consumerFailure.thenAccept(action);
    }

    /**
     * Waits for every callback scheduled so far to be delivered.
     * <p>
     * The returned future resolves to a list of all processed {@link CompletedToolCall} objects, in the order they were received. If a streaming
     * response consumer throws, the future completes exceptionally with that failure.
     *
     * @return a CompletableFuture that resolves to a list of all processed tool calls
     */
    public CompletableFuture<List<CompletedToolCall>> awaitCallbacks() {
        return callbackChain.get().thenApply(v -> {
            var failure = isNull(consumerFailure) ? null : consumerFailure.getNow(null);
            if (nonNull(failure))
                throw new CompletionException(failure);
            return processedToolCalls.stream().map(ProcessedToolCall::normalized).toList();
        });
    }

    /**
     * Returns the intercepted call at its original choice and tool index, or the original call if it has not completed. Interceptors may change the
     * delivered call's metadata, so matching must use its original position.
     */
    public ToolCall interceptedToolCall(int choiceIndex, ToolCall toolCall) {
        return processedToolCalls.stream()
            .filter(delivery -> delivery.original().index().equals(choiceIndex)
                && delivery.original().toolCall().index().equals(toolCall.index()))
            .map(delivery -> delivery.normalized().toolCall())
            .findFirst()
            .orElse(toolCall);
    }

    /**
     * Applies {@link #messageInterceptor} to the given response, falling back to the un-normalized response when the interceptor fails.
     *
     * @param response the response to normalize
     * @return the response with the interceptor applied
     */
    public ChatResponse normalize(ChatResponse response) {
        if (isNull(messageInterceptor))
            return response;

        try {
            return response.toBuilder()
                .choices(messageInterceptor.intercept(context.withResponse(response)))
                .build();
        } catch (RuntimeException | Error e) {
            safeOnError(e);
            return response;
        }
    }

    /**
     * Applies {@link #partialResponseInterceptor} to the given token, falling back to the un-normalized token when the interceptor fails.
     */
    private String normalize(String partialResponse) {
        if (isNull(partialResponseInterceptor))
            return partialResponse;

        try {
            return partialResponseInterceptor.intercept(context, partialResponse);
        } catch (RuntimeException | Error e) {
            safeOnError(e);
            return partialResponse;
        }
    }

    /**
     * Applies {@link #toolInterceptor} to the given tool call, falling back to the un-normalized tool call when the interceptor fails.
     */
    private CompletedToolCall normalize(CompletedToolCall completeToolCall) {
        if (isNull(toolInterceptor))
            return completeToolCall;

        try {
            return toolInterceptor.intercept(context, completeToolCall);
        } catch (RuntimeException | Error e) {
            safeOnError(e);
            return completeToolCall;
        }
    }

    /**
     * Schedules a callback to run sequentially after all previous callbacks complete. This method ensures that callbacks are executed in the order
     * they are scheduled, maintaining the sequential nature of the callback chain.
     * <p>
     * The tail of the chain is swapped with {@link AtomicReference#getAndSet(Object)}, so each scheduled callback is handed exactly one predecessor
     * and nothing is executed while a lock is held.
     */
    private void scheduleCallback(Runnable callback) {
        var delivered = new CompletableFuture<Void>();
        var previous = callbackChain.getAndSet(delivered);

        previous.thenRunAsync(() -> {
            try {
                if (!cancelled.get() && (isNull(consumerFailure) || !consumerFailure.isDone()))
                    callback.run();
            } catch (RuntimeException | Error e) {
                if (nonNull(consumerFailure))
                    consumerFailure.complete(e);
                else
                    safeOnError(e);
            } finally {
                delivered.complete(null);
            }
        }, ExecutorProvider.callbackExecutor());
    }

    /**
     * Reports an error to the delegate, ignoring any failure of the error callback itself.
     */
    private void safeOnError(Throwable error) {
        if (cancelled.get())
            return;

        try {
            delegate.onError(error);
        } catch (RuntimeException | Error callbackFailure) {
            logger.warn("Chat error callback failed", callbackFailure);
        }
    }
}
