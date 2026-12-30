/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.textprocessing.storage.internal;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;
import jdk.jfr.FlightRecorder;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledInNativeImage;
import org.junit.jupiter.api.condition.EnabledOnJre;
import org.junit.jupiter.api.condition.JRE;
import org.junit.jupiter.api.io.TempDir;
import com.ibm.watsonx.ai.core.Json;
import com.ibm.watsonx.ai.core.auth.Authenticator;
import com.ibm.watsonx.ai.project.ProjectService;
import com.ibm.watsonx.ai.textprocessing.ContainerReference;
import com.ibm.watsonx.ai.textprocessing.textclassification.TextClassificationService;
import com.ibm.watsonx.ai.textprocessing.textextraction.TextExtractionService;
import com.sun.net.httpserver.HttpServer;

@EnabledOnJre(JRE.JAVA_21)
@DisabledInNativeImage
class ContainerReferenceVirtualThreadTest {

    private static final String PINNING_EVENT = "jdk.VirtualThreadPinned";
    private static final Object CONTROL_MONITOR = new Object();

    @Test
    void should_resolve_project_storage_without_pinning_virtual_caller(@TempDir Path directory) throws Exception {
        assumeTrue(FlightRecorder.isAvailable());
        Json.toJson("warm-up");
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        var projectLookups = new AtomicInteger();
        server.createContext("/v2/projects/project", exchange -> {
            try (exchange) {
                projectLookups.incrementAndGet();
                try {
                    Thread.sleep(200);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                var body = """
                    {"metadata":{"guid":"project"},"entity":{"storage":{"properties":{"bucket_name":"bucket","endpoint_url":"%s"}}}}
                    """.formatted(baseUrl).getBytes(UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.createContext("/bucket/file.txt", exchange -> {
            try (exchange) {
                if (exchange.getRequestMethod().equals("DELETE")) {
                    exchange.sendResponseHeaders(204, -1);
                    return;
                }
                var body = "content".getBytes(UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();

        try (var recording = new Recording()) {
            var auth = new LocalAuthenticator();
            var projects = ProjectService.builder().baseUrl(baseUrl).authenticator(auth).timeout(Duration.ofSeconds(5)).build();
            var container = ContainerReference.container();
            var extraction = TextExtractionService.builder().baseUrl(baseUrl).authenticator(auth).projectId("project")
                .documentReference(container).resultReference(container).projectService(projects).build();
            var classification = TextClassificationService.builder().baseUrl(baseUrl).authenticator(auth).projectId("project")
                .documentReference(container).projectService(projects).build();

            recording.enable(PINNING_EVENT).withThreshold(Duration.ofMillis(10)).withStackTrace();
            recording.start();
            long controlThread = runOnVirtualThread(() -> {
                synchronized (CONTROL_MONITOR) {
                    Thread.sleep(100);
                }
                return null;
            });
            long sdkThread = runOnVirtualThread(() -> {
                assertEquals("content", extraction.readFile("ignored", "file.txt"));
                assertTrue(classification.deleteFile("ignored", "file.txt"));
                return null;
            });
            recording.stop();
            assertEquals(2, projectLookups.get());

            var recordingPath = directory.resolve("container-reference.jfr");
            recording.dump(recordingPath);
            var pins = RecordingFile.readAllEvents(recordingPath).stream()
                .filter(event -> PINNING_EVENT.equals(event.getEventType().getName()))
                .toList();
            assertTrue(pins.stream().anyMatch(event -> event.getThread().getJavaThreadId() == controlThread),
                "JFR must detect deliberate pinning on Java 21");
            var projectLookupPins = pins.stream()
                .filter(event -> event.getThread().getJavaThreadId() == sdkThread)
                .filter(ContainerReferenceVirtualThreadTest::isDuringProjectLookup)
                .toList();
            assertTrue(projectLookupPins.isEmpty(), () -> "The project lookup pinned its carrier: " + projectLookupPins);
        } finally {
            server.stop(0);
        }
    }

    private static boolean isDuringProjectLookup(RecordedEvent event) {
        var trace = event.getStackTrace();
        return trace != null && trace.getFrames().stream().anyMatch(frame -> {
            var method = frame.getMethod();
            return ProjectService.class.getName().equals(method.getType().getName()) && "findProject".equals(method.getName());
        });
    }

    private static long runOnVirtualThread(Callable<Void> action) throws Exception {
        var task = new FutureTask<>(action);
        var thread = (Thread) Thread.class.getMethod("startVirtualThread", Runnable.class).invoke(null, task);
        task.get(10, SECONDS);
        return thread.getId();
    }

    private static final class LocalAuthenticator implements Authenticator {
        @Override
        public String token() {
            return "local-fixture";
        }

        @Override
        public CompletableFuture<String> tokenAsync() {
            return CompletableFuture.completedFuture(token());
        }

        @Override
        public String scheme() {
            return "Bearer";
        }
    }
}
