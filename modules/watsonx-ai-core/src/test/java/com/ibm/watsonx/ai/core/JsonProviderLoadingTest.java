/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Objects;
import java.util.ServiceConfigurationError;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import jdk.jfr.FlightRecorder;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledInNativeImage;
import org.junit.jupiter.api.condition.EnabledOnJre;
import org.junit.jupiter.api.condition.JRE;
import org.junit.jupiter.api.io.TempDir;
import com.ibm.watsonx.ai.core.spi.json.JsonProvider;

@DisabledInNativeImage
public class JsonProviderLoadingTest {

    private static final String PROVIDER_DESCRIPTOR = "META-INF/services/" + JsonProvider.class.getName();
    private static final String VIRTUAL_THREAD_PINNED = "jdk.VirtualThreadPinned";
    private static final Object CONTROL_MONITOR = new Object();

    public static class SecondStubJsonProvider extends StubJsonProvider {}

    public static class BlockingJsonProvider extends StubJsonProvider {
        public BlockingJsonProvider() throws InterruptedException {
            waitDuringProviderConstruction();
        }
    }

    private static final class IsolatedJsonLoader extends URLClassLoader {
        private IsolatedJsonLoader() {
            // Load Json in isolation while sharing the SPI types with the test providers.
            super(new URL[] { Json.class.getProtectionDomain().getCodeSource().getLocation() }, seesStub());
        }

        private Class<?> isolatedJson() throws ClassNotFoundException {
            return findClass(Json.class.getName());
        }

        @Override
        public Enumeration<URL> getResources(String name) throws IOException {
            return name.equals(PROVIDER_DESCRIPTOR) ? Collections.emptyEnumeration() : super.getResources(name);
        }
    }

    private static ClassLoader seesStub() {
        return JsonProviderLoadingTest.class.getClassLoader();
    }

    private static ClassLoader seesNothing() {
        return ClassLoader.getPlatformClassLoader();
    }

    private static ClassLoader failsWhenUsed() {
        return new ClassLoader(null) {
            @Override
            public Enumeration<URL> getResources(String name) {
                throw new AssertionError("The fallback class loader must not be used");
            }
        };
    }

    private static ClassLoader servicesFrom(String resource) {
        var parent = seesStub();
        return new ClassLoader(parent) {
            @Override
            public Enumeration<URL> getResources(String name) throws IOException {
                return name.equals(PROVIDER_DESCRIPTOR)
                    ? parent.getResources(resource)
                    : super.getResources(name);
            }
        };
    }

    @Test
    void load_provider_should_use_the_fallback_when_the_primary_finds_nothing() {
        assertInstanceOf(StubJsonProvider.class, Json.loadProvider(seesNothing(), seesStub()));
    }

    @Test
    void load_provider_should_not_use_the_fallback_when_the_primary_finds_a_provider() {
        assertInstanceOf(StubJsonProvider.class, Json.loadProvider(seesStub(), failsWhenUsed()));
    }

    @Test
    void load_provider_should_name_the_bindings_when_no_class_loader_finds_a_provider() {
        var ex = assertThrows(IllegalStateException.class, () -> Json.loadProvider(seesNothing(), seesNothing()));
        assertTrue(ex.getMessage().contains("watsonx-ai-jackson2"));
        assertTrue(ex.getMessage().contains("watsonx-ai-jackson3"));
        assertTrue(ex.getMessage().contains("META-INF/services/com.ibm.watsonx.ai.core.spi.json.JsonProvider"));
    }

    @Test
    void json_should_retry_lookup_until_a_provider_is_found_and_cache_that_provider() throws Exception {
        var thread = Thread.currentThread();
        var contextClassLoader = thread.getContextClassLoader();

        try (var isolated = new IsolatedJsonLoader()) {
            var json = isolated.isolatedJson();
            var toJson = json.getMethod("toJson", Object.class);
            var normalizeObject = json.getMethod("normalizeObject", String.class);
            var encoded = "\"{}\"";

            thread.setContextClassLoader(seesNothing());
            var missing = assertThrows(InvocationTargetException.class, () -> toJson.invoke(null, 1));
            assertTrue(assertInstanceOf(IllegalStateException.class, missing.getCause()).getMessage().startsWith("No JsonProvider found"));

            thread.setContextClassLoader(servicesFrom("json-providers/two-providers.txt"));
            var multiple = assertThrows(InvocationTargetException.class, () -> normalizeObject.invoke(null, encoded));
            assertTrue(assertInstanceOf(IllegalStateException.class, multiple.getCause()).getMessage().startsWith("Multiple JsonProvider"));

            thread.setContextClassLoader(new ClassLoader(seesStub()) {
                @Override
                public Enumeration<URL> getResources(String name) throws IOException {
                    if (name.equals(PROVIDER_DESCRIPTOR))
                        assertFalse(Thread.holdsLock(json), "Provider discovery must run outside the JSON class monitor");
                    return super.getResources(name);
                }
            });
            assertEquals("{}", normalizeObject.invoke(null, encoded));

            thread.setContextClassLoader(failsWhenUsed());
            assertEquals("1", toJson.invoke(null, 1));
        } finally {
            thread.setContextClassLoader(contextClassLoader);
        }
    }

    @Test
    @EnabledOnJre(JRE.JAVA_21)
    void json_provider_construction_should_release_the_virtual_thread_carrier(@TempDir Path directory) throws Exception {
        assumeTrue(FlightRecorder.isAvailable());
        var startVirtualThread = Thread.class.getMethod("startVirtualThread", Runnable.class);
        var recordingPath = directory.resolve("provider-lookup.jfr");
        Thread controlThread;
        Thread lookupThread;

        try (var isolated = new IsolatedJsonLoader(); var recording = new Recording()) {
            var toJson = isolated.isolatedJson().getMethod("toJson", Object.class);
            var lookup = new FutureTask<>(() -> {
                Thread.currentThread().setContextClassLoader(servicesFrom("json-providers/blocking-provider.txt"));
                return toJson.invoke(null, 1);
            });
            var control = new FutureTask<>(() -> {
                synchronized (CONTROL_MONITOR) {
                    waitDuringProviderConstruction();
                }
                return null;
            });

            recording.enable(VIRTUAL_THREAD_PINNED).withThreshold(Duration.ofMillis(1)).withStackTrace();
            recording.start();
            controlThread = (Thread) startVirtualThread.invoke(null, control);
            control.get(5, TimeUnit.SECONDS);
            lookupThread = (Thread) startVirtualThread.invoke(null, lookup);
            assertEquals("1", lookup.get(5, TimeUnit.SECONDS));
            recording.stop();
            recording.dump(recordingPath);
        }

        var events = RecordingFile.readAllEvents(recordingPath);
        assertTrue(wasPinnedWhileWaiting(events, controlThread), "JFR should record pinning in the synchronized control");
        assertFalse(wasPinnedWhileWaiting(events, lookupThread), "Constructing the JSON provider must release the virtual thread's carrier");
    }

    private static void waitDuringProviderConstruction() throws InterruptedException {
        Thread.sleep(30);
    }

    private static boolean wasPinnedWhileWaiting(List<RecordedEvent> events, Thread thread) {
        return events.stream()
            .filter(event -> event.getEventType().getName().equals(VIRTUAL_THREAD_PINNED) && event.getThread().getJavaThreadId() == thread.getId())
            .map(RecordedEvent::getStackTrace)
            .filter(Objects::nonNull)
            .flatMap(trace -> trace.getFrames().stream())
            .anyMatch(frame -> frame.getMethod().getType().getName().equals(JsonProviderLoadingTest.class.getName())
                && frame.getMethod().getName().equals("waitDuringProviderConstruction"));
    }

    @Test
    void resolve_provider_should_list_the_class_names_when_multiple_providers() {
        var ex = assertThrows(IllegalStateException.class,
            () -> Json.resolveProvider(List.of(new StubJsonProvider(), new JsonTest.StubJsonProvider(false))));
        assertTrue(ex.getMessage().contains(StubJsonProvider.class.getName()));
        assertTrue(ex.getMessage().contains(JsonTest.StubJsonProvider.class.getName()));
        assertFalse(ex.getMessage().contains("@"));
    }

    @Test
    void load_provider_should_not_use_the_fallback_when_the_primary_finds_multiple_providers() {
        var ex = assertThrows(IllegalStateException.class,
            () -> Json.loadProvider(servicesFrom("json-providers/two-providers.txt"), failsWhenUsed()));
        assertTrue(ex.getMessage().contains("Multiple JsonProvider implementations found"));
    }

    @Test
    void load_provider_should_not_use_the_fallback_when_the_primary_has_a_broken_provider_descriptor() {
        var ex = assertThrows(ServiceConfigurationError.class,
            () -> Json.loadProvider(servicesFrom("json-providers/missing-provider.txt"), failsWhenUsed()));
        assertTrue(ex.getMessage().contains("MissingJsonProvider"));
    }
}
