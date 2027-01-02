/*
 * Copyright 2025 IBM Corporation
 * SPDX-License-Identifier: Apache-2.0
 */
package com.ibm.watsonx.ai.core.factory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.ArrayList;
import java.util.List;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledInNativeImage;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

@DisabledInNativeImage
public class HttpClientFactoryReadTimeoutTest {

    private static final String ENV = "WATSONX_HTTP_READ_TIMEOUT_MS";
    private static final long DEFAULT_READ_TIMEOUT_MILLIS = 1_800_000;

    @BeforeAll
    static void initializeFactory() {
        HttpClientFactory.readTimeoutMillis(null);
    }

    @Test
    void should_use_the_default_read_timeout_when_no_value_is_supplied() {
        var warnings = new ArrayList<String>();

        assertEquals(DEFAULT_READ_TIMEOUT_MILLIS, readTimeoutMillis(null, warnings));
        assertTrue(warnings.isEmpty());
    }

    @ParameterizedTest
    @CsvSource({ "5000,5000", "'  7500  ',7500", "0,0", "9223372036854775807,9223372036854775807" })
    void should_use_the_configured_read_timeout(String value, long expected) {
        var warnings = new ArrayList<String>();

        assertEquals(expected, readTimeoutMillis(value, warnings));
        assertTrue(warnings.isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = { "-1", "abc", "", "   ", "1.5", "99999999999999999999" })
    void should_fall_back_to_the_default_read_timeout_and_warn_when_the_value_is_invalid(String value) {
        var warnings = new ArrayList<String>();

        assertEquals(DEFAULT_READ_TIMEOUT_MILLIS, readTimeoutMillis(value, warnings));
        assertEquals(List.of("Ignoring invalid " + ENV + ". Using the default HTTP read timeout of " + DEFAULT_READ_TIMEOUT_MILLIS + " ms."),
            warnings);
    }

    private static long readTimeoutMillis(String value, List<String> warnings) {
        var logger = (Logger) LogManager.getLogger(HttpClientFactory.class);
        var appender = new AbstractAppender("read-timeout-capture", null, null, true, null) {
            @Override
            public void append(LogEvent event) {
                warnings.add(event.getMessage().getFormattedMessage());
            }
        };
        appender.start();
        logger.addAppender(appender);
        try {
            return HttpClientFactory.readTimeoutMillis(value);
        } finally {
            logger.removeAppender(appender);
            appender.stop();
        }
    }
}
