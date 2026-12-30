/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.timeseries;

import static com.ibm.watsonx.ai.core.internal.ImmutableCollections.copyMap;
import static java.util.Objects.isNull;
import static java.util.Objects.nonNull;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

/**
 * A data structure for building and storing columnar forecast data, where each key corresponds to a column name and maps to a list of values.
 * <p>
 * <b>Example usage:</b>
 *
 * <pre>{@code
 * var data = ForecastData.create()
 *     .add("date", "2020-01-01T00:00:00")
 *     .add("date", "2020-01-01T01:00:00")
 *     .add("date", "2020-01-05T01:00:00")
 *     .add("ID1", "D1", 3)
 *     .addAll("TARGET1", 1.46, 2.34, 4.55);
 * }</pre>
 *
 */
public final class ForecastData {

    private final Map<String, List<Object>> data;

    private ForecastData(Map<String, List<Object>> data) {
        this.data = data;
    }

    ForecastData snapshot() {
        return data instanceof Snapshot ? this : new ForecastData(snapshotColumns(data));
    }

    static Map<String, List<Object>> snapshotColumns(Map<String, List<Object>> columns) {
        return isNull(columns) || columns instanceof Snapshot ? columns : new Snapshot(columns);
    }

    /**
     * Adds a single value to the list for the specified column key.
     *
     * @param key the column name
     * @param value the value to add
     * @return {@code ForecastData} instance for method chaining
     */
    public ForecastData add(String key, Object value) {
        data.computeIfAbsent(key, k -> new ArrayList<>()).add(value);
        return this;
    }

    /**
     * Adds the same value multiple times to the list for the specified column key.
     *
     * @param key the column name
     * @param value the value to repeat
     * @param times the number of times the value should be added
     * @return {@code ForecastData} instance for method chaining
     */
    public ForecastData add(String key, Object value, int times) {
        List<Object> list = data.computeIfAbsent(key, k -> new ArrayList<>());
        IntStream.range(0, times).forEach(i -> list.add(value));
        return this;
    }

    /**
     * Adds multiple values to the list for the specified column key.
     *
     * @param key the column name
     * @param values the collection of values to add
     * @return {@code ForecastData} instance for method chaining
     */
    public ForecastData addAll(String key, Collection<?> values) {
        data.computeIfAbsent(key, k -> new ArrayList<>()).addAll(values);
        return this;
    }

    /**
     * Adds multiple values to the list for the specified column key.
     *
     * @param key the column name
     * @param values the collection of values to add
     * @return {@code ForecastData} instance for method chaining
     */
    public ForecastData addAll(String key, Object... values) {
        return addAll(key, Arrays.asList(values));
    }

    /**
     * Checks if the data contains the specified column key.
     *
     * @param key the column name to check
     * @return true if the key exists, false otherwise
     */
    public boolean containsKey(String key) {
        return data.containsKey(key);
    }

    /**
     * Retrieves the list of values associated with the specified column key.
     *
     * @param key the column name
     * @return the list of values, or null if the key is not present
     */
    public List<Object> get(String key) {
        var values = data.get(key);
        return values == null ? null : Collections.unmodifiableList(values);
    }

    /**
     * Returns a read-only view of the columnar data.
     * <p>
     * The map and its column lists reflect later additions to this instance through {@code add} and {@code addAll}.
     *
     * @return a read-only map from column names to lists of values
     */
    public Map<String, List<Object>> asMap() {
        if (data instanceof Snapshot)
            return data;

        return Collections.unmodifiableMap(new AbstractMap<>() {
            @Override
            public List<Object> get(Object key) {
                var values = data.get(key);
                return isNull(values) ? null : Collections.unmodifiableList(values);
            }

            @Override
            public boolean containsKey(Object key) {
                return data.containsKey(key);
            }

            @Override
            public Set<Entry<String, List<Object>>> entrySet() {
                return new AbstractSet<>() {
                    @Override
                    public Iterator<Entry<String, List<Object>>> iterator() {
                        return data.entrySet().stream()
                            .<Entry<String, List<Object>>>map(entry -> new SimpleImmutableEntry<>(entry.getKey(),
                                isNull(entry.getValue()) ? null : Collections.unmodifiableList(entry.getValue())))
                            .iterator();
                    }

                    @Override
                    public int size() {
                        return data.size();
                    }
                };
            }
        });
    }

    // Only maps copied by the SDK carry this type, so a request can reuse them safely.
    private static final class Snapshot extends AbstractMap<String, List<Object>> {
        private final Map<String, List<Object>> columns;

        private Snapshot(Map<String, List<Object>> columns) {
            this.columns = copyMap(columns);
        }

        @Override
        public List<Object> get(Object key) {
            return columns.get(key);
        }

        @Override
        public boolean containsKey(Object key) {
            return columns.containsKey(key);
        }

        @Override
        public Set<Entry<String, List<Object>>> entrySet() {
            return columns.entrySet();
        }
    }

    /**
     * Creates a new instance of {@code ForecastData}.
     * <p>
     * <b>Example usage:</b>
     *
     * <pre>{@code
     * var data = ForecastData.create()
     *     .add("date", "2020-01-01T00:00:00")
     *     .add("date", "2020-01-01T01:00:00")
     *     .add("date", "2020-01-05T01:00:00")
     *     .add("ID1", "D1", 3)
     *     .addAll("TARGET1", 1.46, 2.34, 4.55);
     * }</pre>
     *
     * @return a new instance of the {@code ForecastData} class
     */
    public static ForecastData create() {
        return from(null);
    }

    /**
     * Creates a new instance of {@code ForecastData} from the given map.
     *
     * @param data the columnar data map to copy
     * @return a new {@code ForecastData} instance containing a copy of the given map
     */
    public static ForecastData from(Map<String, List<Object>> data) {
        var columns = new LinkedHashMap<String, List<Object>>();
        if (nonNull(data))
            data.forEach((key, values) -> columns.put(key, isNull(values) ? null : new ArrayList<>(values)));
        return new ForecastData(columns);
    }

    @Override
    public int hashCode() {
        final int prime = 31;
        int result = 1;
        result = prime * result + ((data == null) ? 0 : data.hashCode());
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
        ForecastData other = (ForecastData) obj;
        if (data == null) {
            if (other.data != null)
                return false;
        } else if (!data.equals(other.data))
            return false;
        return true;
    }

    @Override
    public String toString() {
        return "ForecastData [data=" + data + "]";
    }
}
