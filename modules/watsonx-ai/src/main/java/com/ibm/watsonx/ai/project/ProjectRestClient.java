/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.project;

import java.util.Optional;
import java.util.ServiceLoader;
import java.util.function.Supplier;
import com.ibm.watsonx.ai.WatsonxRestClient;
import com.ibm.watsonx.ai.core.exception.WatsonxException;

/**
 * Abstraction of a REST client for interacting with the IBM watsonx Platform Projects API.
 */
public abstract class ProjectRestClient extends WatsonxRestClient {

    protected ProjectRestClient(Builder builder) {
        super(builder);
    }

    /**
     * Finds the project with the given ID.
     *
     * @param projectId the project UUID
     * @return an {@link Optional} containing the {@link Project} if found, or {@link Optional#empty()} if not found
     */
    public abstract Optional<Project> findProject(String projectId);

    /**
     * Retrieves a project, propagating a service error if it is missing.
     *
     * @param projectId the project UUID
     * @param include the comma-separated sections to include, or {@code null}
     * @return the project details
     */
    public Project getProject(String projectId, String include) {
        if (include != null && !include.isBlank())
            throw new UnsupportedOperationException("This project client does not support the include parameter");
        return findProject(projectId).orElseThrow(() -> new WatsonxException(404));
    }

    /**
     * Creates a new {@link Builder} using the first available {@link ProjectRestClientBuilderFactory} discovered via {@link ServiceLoader}.
     * <p>
     * If no factory is found, falls back to the default {@link DefaultRestClient}.
     */
    static ProjectRestClient.Builder builder() {
        return ServiceLoader.load(ProjectRestClientBuilderFactory.class).findFirst()
            .map(Supplier::get)
            .orElse(DefaultRestClient.builder());
    }

    /**
     * Builder abstract class for constructing {@link ProjectRestClient} instances.
     */
    public abstract static class Builder extends WatsonxRestClient.Builder<ProjectRestClient, Builder> {}

    /**
     * Service Provider Interface for supplying custom {@link Builder} implementations.
     */
    public interface ProjectRestClientBuilderFactory extends Supplier<ProjectRestClient.Builder> {}
}
