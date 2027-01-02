/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.timeseries;

import static java.util.Objects.requireNonNull;
import static java.util.Objects.requireNonNullElse;
import java.util.ArrayList;
import java.util.List;

/**
 * Represents the input schema definition for a time series forecast request.
 * <p>
 * <b>Example usage:</b>
 *
 * <pre>{@code
 * InputSchema schema = InputSchema.builder()
 *     .timestampColumn("date")
 *     .addIdColumn("ID1")
 *     .build();
 * }</pre>
 */
public final class InputSchema {
    private final String timestampColumn;
    private final List<String> idColumns;
    private final String freq;
    private final List<String> targetColumns;
    private final List<String> observableColumns;
    private final List<String> controlColumns;
    private final List<String> conditionalColumns;
    private final List<String> staticCategoricalColumns;

    /**
     * Constructs an InputSchema instance using the provided builder.
     *
     * @param builder the builder instance
     */
    private InputSchema(Builder builder) {
        timestampColumn = requireNonNull(builder.timestampColumn, "The timestampColumn must be provided");
        idColumns = builder.idColumns.isEmpty() ? null : List.copyOf(builder.idColumns);
        freq = builder.freq;
        targetColumns = builder.targetColumns.isEmpty() ? null : List.copyOf(builder.targetColumns);
        observableColumns = builder.observableColumns.isEmpty() ? null : List.copyOf(builder.observableColumns);
        controlColumns = builder.controlColumns.isEmpty() ? null : List.copyOf(builder.controlColumns);
        conditionalColumns = builder.conditionalColumns.isEmpty() ? null : List.copyOf(builder.conditionalColumns);
        staticCategoricalColumns = builder.staticCategoricalColumns.isEmpty() ? null : List.copyOf(builder.staticCategoricalColumns);
    }

    /**
     * Gets the timestamp column name.
     *
     * @return the timestamp column name
     */
    public String timestampColumn() {
        return timestampColumn;
    }

    /**
     * Gets the list of ID columns.
     *
     * @return the list of ID column names
     */
    public List<String> idColumns() {
        return idColumns;
    }

    /**
     * Gets the frequency of the time series.
     *
     * @return the frequency string
     */
    public String freq() {
        return freq;
    }

    /**
     * Gets the list of target columns.
     *
     * @return the list of target column names
     */
    public List<String> targetColumns() {
        return targetColumns;
    }

    /**
     * Returns the names of observable features available in the historical data and, when provided, for the forecast horizon.
     *
     * @return the column names, or {@code null} if unspecified
     */
    public List<String> observableColumns() {
        return observableColumns;
    }

    /**
     * Returns the names of control features known for the forecast horizon.
     *
     * @return the column names, or {@code null} if unspecified
     */
    public List<String> controlColumns() {
        return controlColumns;
    }

    /**
     * Returns the names of conditional features supplied as model inputs.
     *
     * @return the column names, or {@code null} if unspecified
     */
    public List<String> conditionalColumns() {
        return conditionalColumns;
    }

    /**
     * Returns the names of categorical features that remain constant within a series.
     *
     * @return the column names, or {@code null} if unspecified
     */
    public List<String> staticCategoricalColumns() {
        return staticCategoricalColumns;
    }

    /**
     * Returns a new {@link Builder} instance.
     * <p>
     * <b>Example usage:</b>
     *
     * <pre>{@code
     * InputSchema schema = InputSchema.builder()
     *     .timestampColumn("date")
     *     .addIdColumn("ID1")
     *     .build();
     * }</pre>
     *
     * @return {@link Builder} instance.
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * The builder class for constructing InputSchema instances.
     */
    public final static class Builder {
        private String timestampColumn;
        private List<String> idColumns;
        private String freq;
        private List<String> targetColumns;
        private List<String> observableColumns = List.of();
        private List<String> controlColumns = List.of();
        private List<String> conditionalColumns = List.of();
        private List<String> staticCategoricalColumns = List.of();

        /**
         * Prevents direct instantiation of the {@code Builder}.
         */
        protected Builder() {
            this.idColumns = new ArrayList<>();
            this.targetColumns = new ArrayList<>();
        }

        /**
         * Sets the name of the column to be treated as the timestamp.
         * <p>
         * Although not strictly required, it is strongly recommended to use an ISO 8601 format with a UTC offset (e.g.,
         * {@code 2024-10-18T01:09:21.454746+00:00}) to avoid ambiguities such as those caused by daylight saving time.
         *
         * @param timestampColumn the timestamp column name (1–100 characters, must match {@code ^\S.*\S$|^\S$})
         * @return {@code Builder} instance for method chaining
         */
        public Builder timestampColumn(String timestampColumn) {
            this.timestampColumn = timestampColumn;
            return this;
        }

        /**
         * Sets the list of columns that define a unique key for each time series. This acts like a compound primary key in a database table. Replaces
         * any previously set id columns, use {@link #addIdColumn(String)} to append a single column.
         *
         * @param idColumns list of id column names (max 10 items, each 0–100 characters)
         * @return {@code Builder} instance for method chaining
         */
        public Builder idColumns(List<String> idColumns) {
            this.idColumns = new ArrayList<>(requireNonNullElse(idColumns, List.<String>of()));
            return this;
        }

        /**
         * Sets the list of columns that define a unique key for each time series. This acts like a compound primary key in a database table. Replaces
         * any previously set id columns, use {@link #addIdColumn(String)} to append a single column.
         *
         * @param idColumns list of id column names (max 10 items, each 0–100 characters)
         * @return {@code Builder} instance for method chaining
         */
        public Builder idColumns(String... idColumns) {
            return idColumns(List.of(idColumns));
        }

        /**
         * Adds a id column to the list.
         *
         * @param idColumn the name of the id column
         * @return {@code Builder} instance for method chaining
         */
        public Builder addIdColumn(String idColumn) {
            idColumns.add(idColumn);
            return this;
        }

        /**
         * Sets the frequency of the time series data for the given timestamp column. If not provided, we will attempt to infer it from the data.
         *
         * @param freq a valid frequency string (max 100 characters, must match {@code ^\d*\.?\d*(B|D|W|M|Q|Y|h|min|s|ms|us|ns)?$})
         * @return {@code Builder} instance for method chaining
         */
        public Builder freq(String freq) {
            this.freq = freq;
            return this;
        }

        /**
         * Sets the names of the target columns-variables to be forecasted by the model. Replaces any previously set target columns; use
         * {@link #addTargetColumn(String)} to append a single column.
         *
         * @param targetColumns list of target column names (max 500 items, each 0–100 characters)
         * @return {@code Builder} instance for method chaining
         */
        public Builder targetColumns(List<String> targetColumns) {
            this.targetColumns = new ArrayList<>(requireNonNullElse(targetColumns, List.<String>of()));
            return this;
        }

        /**
         * Sets the names of the target columns-variables to be forecasted by the model. Replaces any previously set target columns; use
         * {@link #addTargetColumn(String)} to append a single column.
         *
         * @param targetColumns list of target column names (max 500 items, each 0–100 characters)
         * @return {@code Builder} instance for method chaining
         */
        public Builder targetColumns(String... targetColumns) {
            return targetColumns(List.of(targetColumns));
        }

        /**
         * Adds a target column to the list.
         *
         * @param targetColumn the name of the target column
         * @return {@code Builder} instance for method chaining
         */
        public Builder addTargetColumn(String targetColumn) {
            targetColumns.add(targetColumn);
            return this;
        }

        /**
         * Sets the names of observable features available in the historical data and, when provided, for the forecast horizon.
         *
         * @param observableColumns the column names
         * @return {@code Builder} instance for method chaining
         */
        public Builder observableColumns(List<String> observableColumns) {
            this.observableColumns = List.copyOf(requireNonNullElse(observableColumns, List.of()));
            return this;
        }

        /**
         * Sets the names of observable features available in the historical data and, when provided, for the forecast horizon.
         *
         * @param observableColumns the column names
         * @return {@code Builder} instance for method chaining
         */
        public Builder observableColumns(String... observableColumns) {
            return observableColumns(List.of(observableColumns));
        }

        /**
         * Sets the names of control features known for the forecast horizon.
         *
         * @param controlColumns the column names
         * @return {@code Builder} instance for method chaining
         */
        public Builder controlColumns(List<String> controlColumns) {
            this.controlColumns = List.copyOf(requireNonNullElse(controlColumns, List.of()));
            return this;
        }

        /**
         * Sets the names of control features known for the forecast horizon.
         *
         * @param controlColumns the column names
         * @return {@code Builder} instance for method chaining
         */
        public Builder controlColumns(String... controlColumns) {
            return controlColumns(List.of(controlColumns));
        }

        /**
         * Sets the names of conditional features supplied as model inputs.
         *
         * @param conditionalColumns the column names
         * @return {@code Builder} instance for method chaining
         */
        public Builder conditionalColumns(List<String> conditionalColumns) {
            this.conditionalColumns = List.copyOf(requireNonNullElse(conditionalColumns, List.of()));
            return this;
        }

        /**
         * Sets the names of conditional features supplied as model inputs.
         *
         * @param conditionalColumns the column names
         * @return {@code Builder} instance for method chaining
         */
        public Builder conditionalColumns(String... conditionalColumns) {
            return conditionalColumns(List.of(conditionalColumns));
        }

        /**
         * Sets the names of categorical features that remain constant within a series.
         *
         * @param staticCategoricalColumns the column names
         * @return {@code Builder} instance for method chaining
         */
        public Builder staticCategoricalColumns(List<String> staticCategoricalColumns) {
            this.staticCategoricalColumns = List.copyOf(requireNonNullElse(staticCategoricalColumns, List.of()));
            return this;
        }

        /**
         * Sets the names of categorical features that remain constant within a series.
         *
         * @param staticCategoricalColumns the column names
         * @return {@code Builder} instance for method chaining
         */
        public Builder staticCategoricalColumns(String... staticCategoricalColumns) {
            return staticCategoricalColumns(List.of(staticCategoricalColumns));
        }

        /**
         * Builds and returns an InputSchema instance.
         *
         * @return {@link InputSchema} instance
         */
        public InputSchema build() {
            return new InputSchema(this);
        }
    }

    @Override
    public int hashCode() {
        final int prime = 31;
        int result = 1;
        result = prime * result + ((timestampColumn == null) ? 0 : timestampColumn.hashCode());
        result = prime * result + ((idColumns == null) ? 0 : idColumns.hashCode());
        result = prime * result + ((freq == null) ? 0 : freq.hashCode());
        result = prime * result + ((targetColumns == null) ? 0 : targetColumns.hashCode());
        result = prime * result + ((observableColumns == null) ? 0 : observableColumns.hashCode());
        result = prime * result + ((controlColumns == null) ? 0 : controlColumns.hashCode());
        result = prime * result + ((conditionalColumns == null) ? 0 : conditionalColumns.hashCode());
        result = prime * result + ((staticCategoricalColumns == null) ? 0 : staticCategoricalColumns.hashCode());
        return result;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj)
            return true;
        if (obj == null)
            return false;
        if (getClass() != obj.getClass())
            return false;
        InputSchema other = (InputSchema) obj;
        if (timestampColumn == null) {
            if (other.timestampColumn != null)
                return false;
        } else if (!timestampColumn.equals(other.timestampColumn))
            return false;
        if (idColumns == null) {
            if (other.idColumns != null)
                return false;
        } else if (!idColumns.equals(other.idColumns))
            return false;
        if (freq == null) {
            if (other.freq != null)
                return false;
        } else if (!freq.equals(other.freq))
            return false;
        if (targetColumns == null) {
            if (other.targetColumns != null)
                return false;
        } else if (!targetColumns.equals(other.targetColumns))
            return false;
        if (observableColumns == null) {
            if (other.observableColumns != null)
                return false;
        } else if (!observableColumns.equals(other.observableColumns))
            return false;
        if (controlColumns == null) {
            if (other.controlColumns != null)
                return false;
        } else if (!controlColumns.equals(other.controlColumns))
            return false;
        if (conditionalColumns == null) {
            if (other.conditionalColumns != null)
                return false;
        } else if (!conditionalColumns.equals(other.conditionalColumns))
            return false;
        if (staticCategoricalColumns == null) {
            if (other.staticCategoricalColumns != null)
                return false;
        } else if (!staticCategoricalColumns.equals(other.staticCategoricalColumns))
            return false;
        return true;
    }

    @Override
    public String toString() {
        return "InputSchema [timestampColumn=" + timestampColumn + ", idColumns=" + idColumns + ", freq=" + freq + ", targetColumns="
            + targetColumns + ", observableColumns=" + observableColumns + ", controlColumns=" + controlColumns
            + ", conditionalColumns=" + conditionalColumns + ", staticCategoricalColumns=" + staticCategoricalColumns + "]";
    }
}