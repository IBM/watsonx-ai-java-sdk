/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.deployment;

import com.ibm.watsonx.ai.WatsonxParameters;

/**
 * Represents a set of parameters used to retrieve deployment details.
 * <p>
 * <b>Example usage:</b>
 *
 * <pre>{@code
 * FindByIdRequest.builder()
 *     .deploymentId("...")
 *     .spaceId("...")
 *     .build();
 * }</pre>
 *
 */
public final class FindByIdRequest extends WatsonxParameters {
    private final String deploymentId;
    private final Boolean attemptActivation;

    private FindByIdRequest(Builder builder) {
        super(builder);
        deploymentId = builder.deploymentId;
        attemptActivation = builder.attemptActivation;
    }

    /**
     * Returns the deployment identifier.
     *
     * @return the deployment id
     */
    public String deploymentId() {
        return deploymentId;
    }

    /**
     * Returns whether the server should try to activate a suspended deployment.
     *
     * @return the activation setting, or {@code null} to use the server default
     */
    public Boolean attemptActivation() {
        return attemptActivation;
    }

    /**
     * Returns a new {@link Builder} instance.
     * <p>
     * <b>Example usage:</b>
     *
     * <pre>{@code
     * FindByIdRequest.builder()
     *     .deploymentId("...")
     *     .spaceId("...")
     *     .build();
     * }</pre>
     *
     * @return {@link Builder} instance.
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Builder class for constructing {@link FindByIdRequest} instances.
     */
    public final static class Builder extends WatsonxParameters.Builder<Builder> {
        private String deploymentId;
        private Boolean attemptActivation;

        private Builder() {}

        /**
         * Sets the deployment identifier.
         *
         * @param deploymentId the deployment ID
         */
        public Builder deploymentId(String deploymentId) {
            this.deploymentId = deploymentId;
            return this;
        }

        /**
         * Requests activation when retrieving details for a suspended deployment.
         *
         * @param attemptActivation whether to attempt activation
         * @return this builder
         */
        public Builder attemptActivation(Boolean attemptActivation) {
            this.attemptActivation = attemptActivation;
            return this;
        }

        /**
         * Builds a {@link FindByIdRequest} instance.
         *
         * @return a new instance of {@link FindByIdRequest}
         */
        public FindByIdRequest build() {
            return new FindByIdRequest(this);
        }
    }

    @Override
    public int hashCode() {
        final int prime = 31;
        int result = super.hashCode();
        result = prime * result + ((deploymentId == null) ? 0 : deploymentId.hashCode());
        result = prime * result + ((attemptActivation == null) ? 0 : attemptActivation.hashCode());
        return result;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj)
            return true;
        if (!super.equals(obj))
            return false;
        FindByIdRequest other = (FindByIdRequest) obj;
        if (deploymentId == null) {
            if (other.deploymentId != null)
                return false;
        } else if (!deploymentId.equals(other.deploymentId))
            return false;
        if (attemptActivation == null) {
            if (other.attemptActivation != null)
                return false;
        } else if (!attemptActivation.equals(other.attemptActivation))
            return false;
        return true;
    }

    @Override
    public String toString() {
        return "FindByIdRequest [projectId=" + projectId + ", spaceId=" + spaceId + ", transactionId=" + transactionId + ", deploymentId="
            + deploymentId + ", attemptActivation=" + attemptActivation + "]";
    }
}
