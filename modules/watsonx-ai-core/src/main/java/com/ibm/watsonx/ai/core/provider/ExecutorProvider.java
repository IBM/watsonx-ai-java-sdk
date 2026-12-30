/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.core.provider;

import static java.util.Objects.isNull;
import static java.util.Objects.nonNull;
import java.lang.reflect.Method;
import java.util.ServiceLoader;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.ibm.watsonx.ai.core.spi.executor.CallbackExecutorProvider;
import com.ibm.watsonx.ai.core.spi.executor.CpuExecutorProvider;
import com.ibm.watsonx.ai.core.spi.executor.IOExecutorProvider;

/**
 * Provides the three shared {@link Executor} instances used across the SDK. Each is created lazily on first use and then reused for the lifetime of
 * the JVM, so that work is dispatched onto a well-defined pool instead of ad-hoc threads.
 *
 * <p>
 * The executors are separated by the kind of work they run:
 * <ul>
 * <li><b>{@link #cpuExecutor()}</b> - CPU-bound work such as JSON (de)serialization. Defaults to the {@link ForkJoinPool#commonPool() common
 * pool}.</li>
 * <li><b>{@link #ioExecutor()}</b> - the executor of the SDK's singleton HTTP client and internal asynchronous work such as retry scheduling. The
 * default transport delivers HTTP responses, parses SSE chunks and invokes {@code TextGenerationHandler} during stream processing on this executor.
 * Defaults to virtual threads on Java 21+ and to a cached thread pool on Java 17-20. The {@code WATSONX_IO_EXECUTOR_THREADS} environment variable can
 * cap the pool size.</li>
 * <li><b>{@link #callbackExecutor()}</b> - runs {@code ChatHandler} callbacks and custom {@code HttpRequestLogger}/{@code HttpResponseLogger}
 * invocations. Defaults to virtual threads on Java 21+ and to a cached thread pool on Java 17-20.</li>
 * </ul>
 *
 * <p>
 * Every executor can be replaced by registering the matching SPI provider ({@link CpuExecutorProvider}, {@link IOExecutorProvider},
 * {@link CallbackExecutorProvider}) via {@link ServiceLoader}; when present, the SPI takes precedence over the defaults described above.
 */
public final class ExecutorProvider {

    private static final ReentrantLock INITIALIZATION_LOCK = new ReentrantLock();
    private static Providers providers;
    private static volatile Executor cpuExecutor;
    private static volatile Executor ioExecutor;
    private static volatile Executor callbackExecutor;

    private ExecutorProvider() {}

    /**
     * Retrieves the shared executor for CPU-bound tasks.
     * <p>
     * This executor is intended for CPU-intensive operations such as JSON parsing, computation, or other processing tasks that should not block I/O
     * threads.
     *
     * @return The shared {@link ExecutorService} for CPU-bound tasks.
     */
    public static Executor cpuExecutor() {
        var current = cpuExecutor;
        if (nonNull(current))
            return current;

        INITIALIZATION_LOCK.lock();
        try {
            if (isNull(cpuExecutor)) {
                var selected = providers();
                var provider = selected.cpu().get();
                if (nonNull(provider)) {
                    selected.logger().trace("Loaded CPU executor from SPI");
                    cpuExecutor = provider.executor();
                } else {
                    cpuExecutor = ForkJoinPool.commonPool();
                }
            }
            return cpuExecutor;
        } finally {
            INITIALIZATION_LOCK.unlock();
        }
    }

    /**
     * Shared executor backing the SDK's singleton {@link java.net.http.HttpClient} and internal asynchronous work such as retry scheduling and
     * default request logging. The default transport parses SSE on this executor. Text generation invokes {@code TextGenerationHandler} during SSE
     * processing. Chat handlers and custom HTTP loggers are dispatched on {@link #callbackExecutor()}.
     * <p>
     * <b>Default behavior:</b>
     * <ul>
     * <li><b>Java 21+:</b> a virtual-thread-per-task executor.</li>
     * <li><b>Java 17-20:</b> a cached thread pool.</li>
     * </ul>
     * The signals of a single streaming response stay sequential regardless of the pool size, so a larger pool only improves throughput when many
     * requests run concurrently.
     * <p>
     * Setting the {@code WATSONX_IO_EXECUTOR_THREADS} environment variable to a positive integer overrides the default with a fixed-size thread pool
     * of that size
     *
     * @return the shared I/O executor
     */
    public static Executor ioExecutor() {
        var current = ioExecutor;
        if (nonNull(current))
            return current;

        INITIALIZATION_LOCK.lock();
        try {
            if (isNull(ioExecutor))
                initializeIoExecutor(providers());
            return ioExecutor;
        } finally {
            INITIALIZATION_LOCK.unlock();
        }
    }

    /**
     * Executor for chat streaming callbacks and custom HTTP loggers.
     * <p>
     * This executor runs {@code ChatHandler} callbacks and custom {@code HttpRequestLogger}/{@code HttpResponseLogger} invocations separately from
     * the shared I/O executor.
     * <p>
     * <b>Default Behavior:</b>
     * <ul>
     * <li><b>Java 21+:</b> Virtual threads</li>
     * <li><b>Java 17-20:</b> Cached thread pool</li>
     * </ul>
     *
     * @return the executor for user callbacks
     */
    public static Executor callbackExecutor() {
        var current = callbackExecutor;
        if (nonNull(current))
            return current;

        INITIALIZATION_LOCK.lock();
        try {
            if (isNull(callbackExecutor))
                initializeCallbackExecutor(providers());
            return callbackExecutor;
        } finally {
            INITIALIZATION_LOCK.unlock();
        }
    }

    // Select the providers with one context class loader without running their constructors during discovery.
    private static Providers providers() {
        if (isNull(providers)) {
            var classLoader = Thread.currentThread().getContextClassLoader();
            var logger = LoggerFactory.getLogger(ExecutorProvider.class);
            providers = new Providers(
                logger,
                new LazyProvider<>(CpuExecutorProvider.class, classLoader),
                new LazyProvider<>(IOExecutorProvider.class, classLoader),
                new LazyProvider<>(CallbackExecutorProvider.class, classLoader));
        }
        return providers;
    }

    private static void initializeIoExecutor(Providers selected) {
        var logger = selected.logger();
        var provider = selected.io().get();
        if (nonNull(provider)) {
            logger.trace("Loaded IO executor from SPI");
            ioExecutor = provider.executor();
            return;
        }

        Integer override = parseIoThreadsOverride(logger);
        if (nonNull(override)) {
            ioExecutor = Executors.newFixedThreadPool(override, namedDaemonThreadFactory("http-io-thread-"));
            logger.debug("Using fixed IO executor with {} threads (WATSONX_IO_EXECUTOR_THREADS)", override);
            return;
        }

        var virtual = newVirtualThreadPerTaskExecutorOrNull("http-io-virtual-thread-");
        if (nonNull(virtual)) {
            ioExecutor = virtual;
            logger.debug("Using virtual thread IO executor (Java 21+)");
            return;
        }

        logger.debug("Virtual threads not available, using cached IO thread pool");
        ioExecutor = Executors.newCachedThreadPool(namedDaemonThreadFactory("http-io-thread-"));
    }

    private static void initializeCallbackExecutor(Providers selected) {
        var logger = selected.logger();
        var provider = selected.callback().get();
        if (nonNull(provider)) {
            logger.trace("Loaded callback executor from SPI");
            callbackExecutor = provider.executor();
            return;
        }

        var virtual = newVirtualThreadPerTaskExecutorOrNull("virtual-thread-");
        if (nonNull(virtual)) {
            callbackExecutor = virtual;
            logger.debug("Using virtual thread executor for callbacks (Java 21+)");
            return;
        }

        logger.debug("Virtual threads not available, using cached thread pool");
        AtomicInteger counter = new AtomicInteger(1);
        callbackExecutor = new ThreadPoolExecutor(
            1,
            Integer.MAX_VALUE,
            60L,
            TimeUnit.SECONDS,
            new SynchronousQueue<>(),
            r -> {
                var thread = new Thread(r, "thread-" + counter.getAndIncrement());
                thread.setDaemon(true);
                return thread;
            }
        );
    }

    /**
     * Creates a virtual-thread-per-task executor whose threads are named {@code <namePrefix><n>}, or returns {@code null} when virtual threads are
     * not available (Java &lt; 21). Reflection is used so the SDK keeps compiling against Java 17.
     *
     * @param namePrefix the prefix used to name the virtual threads
     * @return a virtual-thread-per-task {@link ExecutorService}, or {@code null} on Java &lt; 21
     */
    private static ExecutorService newVirtualThreadPerTaskExecutorOrNull(String namePrefix) {
        try {
            Method ofVirtual = Thread.class.getMethod("ofVirtual");
            Object builder = ofVirtual.invoke(null);
            Class<?> builderInterface = Class.forName("java.lang.Thread$Builder");
            Class<?> ofVirtualInterface = Class.forName("java.lang.Thread$Builder$OfVirtual");
            Method nameMethod = ofVirtualInterface.getMethod("name", String.class, long.class);
            builder = nameMethod.invoke(builder, namePrefix, 1L);
            Method factoryMethod = builderInterface.getMethod("factory");
            ThreadFactory factory = (ThreadFactory) factoryMethod.invoke(builder);
            Method newThreadPerTaskExecutor = Executors.class.getMethod("newThreadPerTaskExecutor", ThreadFactory.class);
            return (ExecutorService) newThreadPerTaskExecutor.invoke(null, factory);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Returns a {@link ThreadFactory} producing daemon threads named {@code <prefix><n>}.
     *
     * @param prefix the thread name prefix
     * @return a daemon thread factory
     */
    private static ThreadFactory namedDaemonThreadFactory(String prefix) {
        AtomicInteger counter = new AtomicInteger(1);
        return r -> {
            var thread = new Thread(r, prefix + counter.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };
    }

    /**
     * Parses the {@code WATSONX_IO_EXECUTOR_THREADS} override.
     *
     * @param logger the logger used to report invalid overrides
     * @return the requested fixed pool size, or {@code null} when the variable is unset or invalid (non-numeric or {@code < 1}), in which case the
     *         default executor is used
     */
    private static Integer parseIoThreadsOverride(Logger logger) {
        var raw = System.getenv("WATSONX_IO_EXECUTOR_THREADS");
        if (isNull(raw) || raw.isBlank())
            return null;
        try {
            int n = Integer.parseInt(raw.trim());
            if (n < 1) {
                logger.warn("Ignoring WATSONX_IO_EXECUTOR_THREADS=\"{}\": value must be >= 1. Using the default IO executor.", raw);
                return null;
            }
            return n;
        } catch (NumberFormatException e) {
            logger.warn("Ignoring WATSONX_IO_EXECUTOR_THREADS=\"{}\": not a valid integer. Using the default IO executor.", raw);
            return null;
        }
    }

    private record Providers(Logger logger, LazyProvider<CpuExecutorProvider> cpu, LazyProvider<IOExecutorProvider> io,
        LazyProvider<CallbackExecutorProvider> callback) {}

    private static final class LazyProvider<T> {
        private final ServiceLoader.Provider<T> provider;
        private T instance;

        private LazyProvider(Class<T> type, ClassLoader classLoader) {
            provider = ServiceLoader.load(type, classLoader).stream().findFirst().orElse(null);
        }

        private T get() {
            if (isNull(instance) && nonNull(provider))
                instance = provider.get();
            return instance;
        }
    }
}
