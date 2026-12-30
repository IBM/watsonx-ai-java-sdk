/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.textprocessing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import com.ibm.watsonx.ai.textprocessing.ExtendedSemanticConfig.GroundingMode;
import com.ibm.watsonx.ai.textprocessing.ExtendedSemanticConfig.SchemaMergeStrategy;
import com.ibm.watsonx.ai.textprocessing.textclassification.TextClassificationSemanticConfig;
import com.ibm.watsonx.ai.textprocessing.textextraction.TextExtractionSemanticConfig;

public class ExtendedSemanticConfigTest {

    private static final Schema INVOICE = Schema.builder().documentType("Invoice").build();
    private static final Schema CONTRACT = Schema.builder().documentType("Contract").build();

    private static TextExtractionSemanticConfig.Builder extraction() {
        return TextExtractionSemanticConfig.builder()
            .defaultModelName("model")
            .enableTextHints(true)
            .enableSchemaKvp(true)
            .groundingMode(GroundingMode.FAST)
            .schemasMergeStrategy(SchemaMergeStrategy.MERGE)
            .forceSchemaName("Invoice")
            .schemas(INVOICE)
            .taskModelNameOverride(Map.of("extraction", "other-model"));
    }

    private static TextClassificationSemanticConfig.Builder classification() {
        return TextClassificationSemanticConfig.builder()
            .defaultModelName("model")
            .enableTextHints(true)
            .enableSchemaKvp(true)
            .groundingMode(GroundingMode.FAST)
            .schemasMergeStrategy(SchemaMergeStrategy.MERGE)
            .forceSchemaName("Invoice")
            .schemas(INVOICE)
            .taskModelNameOverride(Map.of("extraction", "other-model"));
    }

    static Stream<Arguments> differentSingleField() {
        return Stream.of(
            Arguments.of("defaultModelName", (UnaryOperator<TextExtractionSemanticConfig.Builder>) b -> b.defaultModelName("different")),
            Arguments.of("enableTextHints", (UnaryOperator<TextExtractionSemanticConfig.Builder>) b -> b.enableTextHints(false)),
            Arguments.of("enableSchemaKvp", (UnaryOperator<TextExtractionSemanticConfig.Builder>) b -> b.enableSchemaKvp(false)),
            Arguments.of("groundingMode", (UnaryOperator<TextExtractionSemanticConfig.Builder>) b -> b.groundingMode(GroundingMode.PRECISE)),
            Arguments.of("schemasMergeStrategy",
                (UnaryOperator<TextExtractionSemanticConfig.Builder>) b -> b.schemasMergeStrategy(SchemaMergeStrategy.REPLACE)),
            Arguments.of("forceSchemaName", (UnaryOperator<TextExtractionSemanticConfig.Builder>) b -> b.forceSchemaName("Contract")),
            Arguments.of("schemas", (UnaryOperator<TextExtractionSemanticConfig.Builder>) b -> b.schemas(CONTRACT)),
            Arguments.of("taskModelNameOverride",
                (UnaryOperator<TextExtractionSemanticConfig.Builder>) b -> b.taskModelNameOverride(Map.of("extraction", "different"))));
    }

    static Stream<Arguments> unsetSingleField() {
        return Stream.of(
            Arguments.of("defaultModelName", (UnaryOperator<TextExtractionSemanticConfig.Builder>) b -> b.defaultModelName(null)),
            Arguments.of("enableTextHints", (UnaryOperator<TextExtractionSemanticConfig.Builder>) b -> b.enableTextHints(null)),
            Arguments.of("enableSchemaKvp", (UnaryOperator<TextExtractionSemanticConfig.Builder>) b -> b.enableSchemaKvp(null)),
            Arguments.of("groundingMode", (UnaryOperator<TextExtractionSemanticConfig.Builder>) b -> b.groundingMode(null)),
            Arguments.of("schemasMergeStrategy", (UnaryOperator<TextExtractionSemanticConfig.Builder>) b -> b.schemasMergeStrategy(null)),
            Arguments.of("forceSchemaName", (UnaryOperator<TextExtractionSemanticConfig.Builder>) b -> b.forceSchemaName(null)),
            Arguments.of("schemas", (UnaryOperator<TextExtractionSemanticConfig.Builder>) b -> b.schemas((List<Schema>) null)),
            Arguments.of("taskModelNameOverride", (UnaryOperator<TextExtractionSemanticConfig.Builder>) b -> b.taskModelNameOverride(null)));
    }

    @Test
    void should_be_equal_and_have_the_same_hash_code_when_all_fields_match() {
        assertEquals(extraction().build(), extraction().build());
        assertEquals(extraction().build().hashCode(), extraction().build().hashCode());
        assertEquals(classification().build(), classification().build());
        assertEquals(classification().build().hashCode(), classification().build().hashCode());
    }

    @Test
    void should_be_equal_to_itself_and_not_to_null_or_another_type() {
        var config = extraction().build();
        assertEquals(config, config);
        assertNotEquals(config, null);
        assertNotEquals(config, "string");
    }

    @Test
    void should_not_be_equal_across_the_two_configuration_types_with_the_same_values() {
        assertNotEquals(extraction().build(), classification().build());
        assertNotEquals(classification().build(), extraction().build());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("differentSingleField")
    void should_not_be_equal_when_a_single_field_differs(String field, UnaryOperator<TextExtractionSemanticConfig.Builder> change) {
        var original = extraction().build();
        var changed = change.apply(extraction()).build();
        assertNotEquals(original, changed);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unsetSingleField")
    void should_not_be_equal_when_a_single_field_is_unset_on_one_side(String field, UnaryOperator<TextExtractionSemanticConfig.Builder> unset) {
        var full = extraction().build();
        var partial = unset.apply(extraction()).build();
        assertNotEquals(full, partial);
        assertNotEquals(partial, full);
    }

    @Test
    void should_be_equal_when_the_same_field_is_unset_on_both_sides() {
        var a = TextExtractionSemanticConfig.builder().build();
        var b = TextExtractionSemanticConfig.builder().build();
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
    }

    @Test
    void should_return_null_collections_when_they_are_not_set() {
        var config = TextClassificationSemanticConfig.builder().build();
        assertNull(config.schemas());
        assertNull(config.taskModelNameOverride());
    }

    @Test
    void should_snapshot_the_schemas_passed_to_the_builder() {
        var schemas = new ArrayList<>(List.of(INVOICE));
        var extraction = TextExtractionSemanticConfig.builder().schemas(schemas).build();
        var classification = TextClassificationSemanticConfig.builder().schemas(schemas).build();

        schemas.add(CONTRACT);

        for (ExtendedSemanticConfig config : List.of(extraction, classification)) {
            assertEquals(List.of(INVOICE), config.schemas());
            assertThrows(UnsupportedOperationException.class, () -> config.schemas().add(CONTRACT));
            assertThrows(UnsupportedOperationException.class, () -> config.schemas().clear());
        }
    }

    @Test
    void should_expose_the_merge_strategy_and_grounding_mode_as_wire_values() {
        var config = extraction().build();
        assertEquals("merge", config.schemasMergeStrategy());
        assertEquals("fast", config.groundingMode());
        assertEquals("replace", extraction().schemasMergeStrategy(SchemaMergeStrategy.REPLACE).build().schemasMergeStrategy());
        assertEquals("precise", extraction().groundingMode(GroundingMode.PRECISE).build().groundingMode());
    }
}
