/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.it;

import static java.util.Objects.requireNonNull;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.io.TempDir;

abstract class DocumentFixturesTest {

    private final String objectPrefix = "watsonx-sdk-it-" + UUID.randomUUID() + "-";

    @TempDir
    Path fixtureDirectory;

    String objectName(String name) {
        return objectPrefix + name;
    }

    File documentFile(String resourceName) throws IOException {
        var target = fixtureDirectory.resolve(objectName(resourceName));
        try (var resource = requireNonNull(ClassLoader.getSystemResourceAsStream(resourceName), resourceName)) {
            Files.copy(resource, target);
        }
        return target.toFile();
    }
}
