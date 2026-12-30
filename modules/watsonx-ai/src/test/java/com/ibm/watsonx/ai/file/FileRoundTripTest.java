/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.file;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import java.io.ByteArrayInputStream;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import com.ibm.watsonx.ai.core.Json;

public class FileRoundTripTest {

    private static final String FILE_JSON = """
        {
            "id": "file-id",
            "object": "file",
            "bytes": 84,
            "created_at": 1735689600,
            "expires_at": 1735776000,
            "filename": "input.jsonl",
            "purpose": "batch"
        }
        """;

    private static final FileData FILE = new FileData("file-id", "file", 84L, 1735689600L, 1735776000L, "input.jsonl", "batch");

    @Test
    void should_round_trip_uploaded_file_details() {
        var json = Json.toJson(FILE);
        JSONAssert.assertEquals(FILE_JSON, json, true);
        assertEquals(FILE, Json.fromJson(json, FileData.class));
    }

    @Test
    void should_round_trip_a_page_of_files() {
        var list = new FileListResponse("list", List.of(FILE), "file-id", "file-id", true);
        var json = Json.toJson(list);

        JSONAssert.assertEquals("""
            {"object": "list", "data": [%s], "first_id": "file-id", "last_id": "file-id", "has_more": true}
            """.formatted(FILE_JSON), json, true);
        assertEquals(list, Json.fromJson(json, FileListResponse.class));
    }

    @Test
    void should_round_trip_the_confirmation_of_file_deletion() {
        var response = new FileDeleteResponse("file-id", true, "file");
        var json = Json.toJson(response);

        JSONAssert.assertEquals("""
            {"id": "file-id", "deleted": true, "object": "file"}
            """, json, true);
        assertEquals(response, Json.fromJson(json, FileDeleteResponse.class));
    }

    @Test
    void should_compare_upload_fields_and_scope_without_reading_the_stream() {
        var stream = new ByteArrayInputStream(new byte[] { 1, 2, 3 });
        var builder = FileUploadRequest.builder()
            .projectId("project")
            .fileName("input.jsonl")
            .purpose(Purpose.BATCH)
            .inputStream(stream);
        var request = builder.build();
        var sameRequest = builder.build();

        assertEquals(request, sameRequest);
        assertEquals(request.hashCode(), sameRequest.hashCode());

        assertNotEquals(request, builder.fileName("other.jsonl").build());
        builder.fileName("input.jsonl");
        assertNotEquals(request, builder.purpose(null).build());
        builder.purpose(Purpose.BATCH);
        assertNotEquals(request, builder.projectId("other-project").build());
        builder.projectId("project");
        assertNotEquals(request, builder.inputStream(new ByteArrayInputStream(new byte[] { 1, 2, 3 })).build());
        assertEquals(3, stream.available());
    }
}
