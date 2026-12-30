/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledInNativeImage;
import org.junit.jupiter.api.condition.EnabledForJreRange;
import org.junit.jupiter.api.condition.JRE;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import com.ibm.watsonx.ai.core.provider.ExecutorProvider;
import com.ibm.watsonx.ai.core.provider.HttpClientProvider;
import com.ibm.watsonx.ai.core.spi.executor.CallbackExecutorProvider;
import com.ibm.watsonx.ai.core.spi.executor.IOExecutorProvider;
import uk.org.webcompere.systemstubs.environment.EnvironmentVariables;
import uk.org.webcompere.systemstubs.jupiter.SystemStub;
import uk.org.webcompere.systemstubs.jupiter.SystemStubsExtension;

@ExtendWith(SystemStubsExtension.class)
@DisabledInNativeImage
public class ExecutorProviderTest {

    @SystemStub
    private EnvironmentVariables environmentVariables;

    @BeforeEach
    void setUp() {
        resetExecutor("ioExecutor");
        resetExecutor("callbackExecutor");
    }

    @Test
    void should_return_forkjoinpool_for_cpu_executor() throws Exception {
        var instance = ExecutorProvider.cpuExecutor();
        assertEquals(instance, ExecutorProvider.cpuExecutor());
        assertInstanceOf(ForkJoinPool.class, instance);
    }

    @Test
    void should_initialize_the_io_spi_without_holding_a_monitor_and_retry_a_failed_executor(@TempDir Path directory) throws Exception {
        var services = Files.createDirectories(directory.resolve("META-INF/services"));
        Files.writeString(services.resolve(IOExecutorProvider.class.getName()), RetryingIoProvider.class.getName());
        Files.writeString(services.resolve(CallbackExecutorProvider.class.getName()), FixedCallbackProvider.class.getName());
        var classpath = new URL[] {
                directory.toUri().toURL(),
                ExecutorProvider.class.getProtectionDomain().getCodeSource().getLocation(),
                ExecutorProviderTest.class.getProtectionDomain().getCodeSource().getLocation(),
                LoggerFactory.class.getProtectionDomain().getCodeSource().getLocation()
        };
        var thread = Thread.currentThread();
        var previousLoader = thread.getContextClassLoader();
        try (var isolated = new URLClassLoader(classpath, ClassLoader.getPlatformClassLoader())) {
            thread.setContextClassLoader(isolated);
            var createClient = isolated.loadClass(HttpClientProvider.class.getName()).getMethod("httpClient", boolean.class);
            var failure = assertThrows(InvocationTargetException.class, () -> createClient.invoke(null, true));
            assertEquals("Executor initialization failed", assertInstanceOf(IllegalStateException.class, failure.getCause()).getMessage());

            thread.setContextClassLoader(ClassLoader.getPlatformClassLoader());
            var client = createClient.invoke(null, true);
            assertSame(client, createClient.invoke(null, true));
            var callback = isolated.loadClass(ExecutorProvider.class.getName()).getMethod("callbackExecutor");
            assertSame(ForkJoinPool.commonPool(), callback.invoke(null));
        } finally {
            thread.setContextClassLoader(previousLoader);
        }
    }

    public static final class RetryingIoProvider implements IOExecutorProvider {
        private boolean firstAttempt = true;

        public RetryingIoProvider() {
            checkInitializationContext();
            if (ExecutorProvider.cpuExecutor() != ForkJoinPool.commonPool())
                throw new AssertionError("The CPU executor must be available during I/O provider construction");
        }

        @Override
        public Executor executor() {
            checkInitializationContext();
            if (firstAttempt) {
                firstAttempt = false;
                throw new IllegalStateException("Executor initialization failed");
            }
            return Runnable::run;
        }

        private static void checkInitializationContext() {
            if (Thread.holdsLock(ExecutorProvider.class) || Thread.holdsLock(HttpClientProvider.class))
                throw new AssertionError("SPI code must run outside SDK class monitors");

            if (StackWalker.getInstance().walk(frames -> frames.anyMatch(frame -> frame.getClassName().equals(ExecutorProvider.class.getName())
                && frame.getMethodName().equals("<clinit>"))))
                throw new AssertionError("SPI code must run after ExecutorProvider class initialization");
        }
    }

    public static final class FixedCallbackProvider implements CallbackExecutorProvider {
        @Override
        public Executor executor() {
            return ForkJoinPool.commonPool();
        }
    }

    @Test
    void should_return_named_io_executor_by_default() throws Exception {
        environmentVariables.remove("WATSONX_IO_EXECUTOR_THREADS");
        var instance = ExecutorProvider.ioExecutor();
        assertEquals(instance, ExecutorProvider.ioExecutor());
        CompletableFuture<String> threadName = new CompletableFuture<>();
        instance.execute(() -> threadName.complete(Thread.currentThread().getName()));
        assertTrue(threadName.get(3, TimeUnit.SECONDS).startsWith("http-io-"));
    }

    @Test
    @EnabledForJreRange(min = JRE.JAVA_21)
    void should_use_virtual_threads_for_io_executor_by_default() throws Exception {
        environmentVariables.remove("WATSONX_IO_EXECUTOR_THREADS");
        var instance = ExecutorProvider.ioExecutor();
        CompletableFuture<Boolean> isVirtual = new CompletableFuture<>();
        instance.execute(() -> {
            try {
                var method = Thread.class.getMethod("isVirtual");
                isVirtual.complete((boolean) method.invoke(Thread.currentThread()));
            } catch (Exception e) {
                isVirtual.completeExceptionally(e);
            }
        });
        assertTrue(isVirtual.get(3, TimeUnit.SECONDS));
    }

    @Test
    void should_customize_the_thread_numbers_executor_for_io_executor() throws Exception {
        environmentVariables.set("WATSONX_IO_EXECUTOR_THREADS", 3);
        var instance = ExecutorProvider.ioExecutor();
        assertEquals(instance, ExecutorProvider.ioExecutor());
        var threadPoolExecutor = (ThreadPoolExecutor) instance;
        assertEquals(3, threadPoolExecutor.getCorePoolSize());
        assertEquals(3, threadPoolExecutor.getMaximumPoolSize());
    }

    @Test
    void should_ignore_invalid_io_executor_threads_override() throws Exception {
        // A non-positive value must not create a 0-thread pool; the SDK falls back to the default executor.
        environmentVariables.set("WATSONX_IO_EXECUTOR_THREADS", 0);
        var instance = ExecutorProvider.ioExecutor();
        CompletableFuture<String> threadName = new CompletableFuture<>();
        instance.execute(() -> threadName.complete(Thread.currentThread().getName()));
        assertTrue(threadName.get(3, TimeUnit.SECONDS).startsWith("http-io-"));
    }

    @Test
    @EnabledForJreRange(max = JRE.JAVA_20)
    void should_use_callback_executor_with_correct_thread_name_pattern() throws Exception {
        var instance = ExecutorProvider.callbackExecutor();
        assertEquals(instance, ExecutorProvider.callbackExecutor());
        CompletableFuture<String> future = new CompletableFuture<>();
        ExecutorProvider.callbackExecutor().execute(() -> {
            future.complete(Thread.currentThread().getName());
        });
        assertTrue(future.get(3, TimeUnit.SECONDS).startsWith("thread"));
    }

    @Test
    @EnabledForJreRange(max = JRE.JAVA_20)
    void should_use_callback_executor_with_correct_virtual_thread_name_pattern() throws Exception {
        var instance = ExecutorProvider.callbackExecutor();
        assertEquals(instance, ExecutorProvider.callbackExecutor());
        CompletableFuture<String> future = new CompletableFuture<>();
        ExecutorProvider.callbackExecutor().execute(() -> {
            future.complete(Thread.currentThread().getName());
        });
        assertTrue(future.get(3, TimeUnit.SECONDS).startsWith("thread"));
    }

    @Test
    @EnabledForJreRange(min = JRE.JAVA_21)
    void should_provide_shared_io_executor_that_uses_virtual_threads() throws Exception {
        var instance = ExecutorProvider.callbackExecutor();
        assertEquals(instance, ExecutorProvider.callbackExecutor());
        CompletableFuture<String> future = new CompletableFuture<>();
        ExecutorProvider.callbackExecutor().execute(() -> {
            try {
                var method = Thread.class.getMethod("isVirtual");
                assertTrue((boolean) method.invoke(Thread.currentThread()));
                assertTrue(Thread.currentThread().getName().startsWith("virtual-thread-"));
                future.complete("Done");
            } catch (Exception e) {
                fail(e);
            }
        });
        assertEquals("Done", future.get(5, TimeUnit.SECONDS));
    }

    private void resetExecutor(String fieldName) {
        try {
            Field field = ExecutorProvider.class.getDeclaredField(fieldName);
            field.setAccessible(true);
            field.set(null, null);
        } catch (Exception e) {
            fail(e);
        }
    }
}
