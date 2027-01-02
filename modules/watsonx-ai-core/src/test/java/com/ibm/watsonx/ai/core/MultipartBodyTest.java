/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.http.HttpRequest.BodyPublisher;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledInNativeImage;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.junit.jupiter.MockitoExtension;
import com.ibm.watsonx.ai.core.http.MultipartBody;

@ExtendWith(MockitoExtension.class)
@DisabledInNativeImage
public class MultipartBodyTest {

    @Test
    void should_build_multipart_body_with_parts_and_input_stream() {

        MultipartBody multipartBody = MultipartBody.builder()
            .addPart("model", "openai/whisper-tiny")
            .addPart("language", "it")
            .addInputStream("file", "audio.mp3", new ByteArrayInputStream("test".getBytes()))
            .build();

        assertEquals("multipart/form-data; boundary=----watsonx-ai-sdk", multipartBody.contentType());
        assertNotNull(multipartBody.body());
    }

    @Test
    void should_throw_null_pointer_exception_when_adding_part_with_null_name_or_value() {

        var ex = assertThrows(NullPointerException.class, () -> MultipartBody.builder().addPart(null, "test").build());
        assertEquals("The name must be provided", ex.getMessage());

        ex = assertThrows(NullPointerException.class, () -> MultipartBody.builder().addPart("model", null).build());
        assertEquals("The value must be provided", ex.getMessage());
    }

    @Test
    void should_throw_null_pointer_exception_when_adding_input_stream_with_null_arguments() {

        var ex = assertThrows(NullPointerException.class,
            () -> MultipartBody.builder().addInputStream(null, "audio.mp3", new ByteArrayInputStream("test".getBytes())).build());
        assertEquals("The name must be provided", ex.getMessage());

        ex = assertThrows(NullPointerException.class,
            () -> MultipartBody.builder().addInputStream("file", null, new ByteArrayInputStream("test".getBytes())).build());
        assertEquals("The fileName must be provided", ex.getMessage());

        ex = assertThrows(NullPointerException.class,
            () -> MultipartBody.builder().addInputStream("file", "audio.mp3", null).build());
        assertEquals("The inputstream must be provided", ex.getMessage());
    }

    @Test
    void should_throw_illegal_state_exception_when_building_with_no_parts() {

        var ex = assertThrows(IllegalStateException.class,
            () -> MultipartBody.builder().build());
        assertEquals("Cannot build multipart body with no parts", ex.getMessage());
    }

    @Test
    void should_escape_injection_chars_in_content_disposition() {

        MultipartBody body = MultipartBody.builder()
            .addInputStream("fi\"le\r\nX-Injected: yes", "a\"\r\nb.mp3", new ByteArrayInputStream("data".getBytes()))
            .build();

        String serialized = new String(body.body(), StandardCharsets.UTF_8);

        assertTrue(serialized.contains("name=\"fi%22le%0D%0AX-Injected: yes\""));
        assertTrue(serialized.contains("filename=\"a%22%0D%0Ab.mp3\""));
        assertFalse(serialized.contains("name=\"fi\"le"));
    }

    @Test
    void should_not_close_caller_input_stream() {

        AtomicBoolean closed = new AtomicBoolean(false);
        InputStream is = new ByteArrayInputStream("data".getBytes()) {
            @Override
            public void close() throws IOException {
                closed.set(true);
                super.close();
            }
        };

        MultipartBody.builder().addInputStream("file", "a.mp3", is).build();
        assertFalse(closed.get(), "the caller's input stream must not be closed by addInputStream");
    }

    @Test
    void should_throw_unchecked_io_exception_when_input_stream_fails() throws Exception {

        var mockInputStream = mock(InputStream.class);
        when(mockInputStream.readAllBytes()).thenThrow(new IOException("ex"));

        var ex = assertThrows(UncheckedIOException.class,
            () -> MultipartBody.builder()
                .addPart("model", "openai/whisper-tiny")
                .addPart("language", "it")
                .addInputStream("file", "audio.mp3", mockInputStream)
                .build());

        assertEquals("ex", ex.getCause().getMessage());
    }

    @Test
    void should_build_multipart_body_with_clean_field_name_without_escaping() {
        com.ibm.watsonx.ai.core.http.MultipartBody body = com.ibm.watsonx.ai.core.http.MultipartBody.builder()
            .addPart("field", "value")
            .build();
        String content = new String(body.body(), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(content.contains("name=\"field\""));
    }

    @Test
    void should_serialize_file_part_with_the_advertised_file_name(@TempDir Path dir) throws Exception {

        var file = Files.writeString(dir.resolve("on-disk.bin"), "file-content");

        var serialized = new String(MultipartBody.builder()
            .addPart("purpose", "batch")
            .addFile("file", "advertised.jsonl", file)
            .build()
            .body(), StandardCharsets.UTF_8);

        assertTrue(serialized.contains("name=\"file\"; filename=\"advertised.jsonl\""));
        assertFalse(serialized.contains("on-disk.bin"));
        assertTrue(serialized.contains("Content-Type: application/octet-stream\r\n\r\nfile-content\r\n"));
        assertTrue(serialized.endsWith("------watsonx-ai-sdk--\r\n"));
    }

    @Test
    void should_read_file_part_when_the_body_is_materialized(@TempDir Path dir) throws Exception {

        var file = Files.writeString(dir.resolve("data.txt"), "first");
        var body = MultipartBody.builder().addFile("file", "data.txt", file).build();

        Files.writeString(file, "second");

        assertTrue(new String(body.body(), StandardCharsets.UTF_8).contains("\r\n\r\nsecond\r\n"));
    }

    @Test
    void should_throw_unchecked_io_exception_when_file_part_is_missing(@TempDir Path dir) {

        var body = MultipartBody.builder().addFile("file", "missing.txt", dir.resolve("missing.txt")).build();

        assertThrows(UncheckedIOException.class, body::body);
    }

    @Test
    void should_throw_null_pointer_exception_when_adding_file_with_null_arguments(@TempDir Path dir) {

        var file = dir.resolve("data.txt");

        var ex = assertThrows(NullPointerException.class, () -> MultipartBody.builder().addFile(null, "data.txt", file));
        assertEquals("The name must be provided", ex.getMessage());

        ex = assertThrows(NullPointerException.class, () -> MultipartBody.builder().addFile("file", null, file));
        assertEquals("The fileName must be provided", ex.getMessage());

        ex = assertThrows(NullPointerException.class, () -> MultipartBody.builder().addFile("file", "data.txt", null));
        assertEquals("The file path must be provided", ex.getMessage());
    }

    @Test
    void should_publish_the_same_bytes_as_the_materialized_body(@TempDir Path dir) throws Exception {

        var file = Files.writeString(dir.resolve("data.txt"), "file-content");
        var body = MultipartBody.builder()
            .addPart("purpose", "batch")
            .addInputStream("stream", "stream.txt", new ByteArrayInputStream("stream-content".getBytes(StandardCharsets.UTF_8)))
            .addFile("file", "data.txt", file)
            .build();

        var publisher = body.bodyPublisher();

        assertArrayEquals(body.body(), read(publisher));
        assertEquals(body.body().length, publisher.contentLength());
    }

    @Test
    void should_reopen_the_file_for_every_subscription(@TempDir Path dir) throws Exception {

        var file = Files.writeString(dir.resolve("data.txt"), "file-content");
        var publisher = MultipartBody.builder().addFile("file", "data.txt", file).build().bodyPublisher();

        var first = read(publisher);
        var second = read(publisher);

        assertArrayEquals(first, second);
        assertTrue(new String(second, StandardCharsets.UTF_8).contains("file-content"));
    }

    @Test
    void should_throw_file_not_found_exception_when_publishing_a_missing_file(@TempDir Path dir) {

        var body = MultipartBody.builder().addFile("file", "missing.txt", dir.resolve("missing.txt")).build();

        assertThrows(FileNotFoundException.class, body::bodyPublisher);
    }

    private static byte[] read(BodyPublisher publisher) throws Exception {
        var out = new ByteArrayOutputStream();
        var done = new CompletableFuture<Void>();
        publisher.subscribe(new Flow.Subscriber<ByteBuffer>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(ByteBuffer item) {
                var bytes = new byte[item.remaining()];
                item.get(bytes);
                out.writeBytes(bytes);
            }

            @Override
            public void onError(Throwable throwable) {
                done.completeExceptionally(throwable);
            }

            @Override
            public void onComplete() {
                done.complete(null);
            }
        });
        done.get(5, TimeUnit.SECONDS);
        return out.toByteArray();
    }
}
