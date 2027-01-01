package com.eypasoft.euframe.system.service;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigMapValuesTest {

    @Test
    void stringValueHandlesNullMapMissingKeyAndNullEntry() {
        assertEquals("fallback", ConfigMapValues.stringValue(null, "siteName", "fallback"));
        assertEquals("fallback", ConfigMapValues.stringValue(Map.of(), "siteName", "fallback"));
        assertNull(ConfigMapValues.stringValue(null, "siteName", null));

        Map<String, Object> withNull = new HashMap<>();
        withNull.put("siteName", null);
        assertEquals("fallback", ConfigMapValues.stringValue(withNull, "siteName", "fallback"));
    }

    @Test
    void stringValuePreservesWhitespaceAndConvertsNonStringValues() {
        Map<String, Object> map = Map.of(
                "empty", "",
                "spaced", "  EUFrame  ",
                "number", 42,
                "flag", true
        );

        assertEquals("", ConfigMapValues.stringValue(map, "empty", "fallback"));
        assertEquals("  EUFrame  ", ConfigMapValues.stringValue(map, "spaced", "fallback"));
        assertEquals("42", ConfigMapValues.stringValue(map, "number", "fallback"));
        assertEquals("true", ConfigMapValues.stringValue(map, "flag", "fallback"));
    }

    @Test
    void booleanValueFromMapHandlesNullMapMissingKeyAndNullEntry() {
        assertTrue(ConfigMapValues.booleanValue(null, "enabled", true));
        assertFalse(ConfigMapValues.booleanValue(null, "enabled", false));
        assertTrue(ConfigMapValues.booleanValue(Map.of(), "enabled", true));
        assertFalse(ConfigMapValues.booleanValue(Map.of(), "enabled", false));

        Map<String, Object> withNull = new HashMap<>();
        withNull.put("enabled", null);
        assertTrue(ConfigMapValues.booleanValue(withNull, "enabled", true));
        assertFalse(ConfigMapValues.booleanValue(withNull, "enabled", false));
    }

    @Test
    void booleanValueHandlesBooleanInstancesStringBooleansAndNonStringValues() {
        Map<String, Object> map = Map.of(
                "boolTrue", Boolean.TRUE,
                "boolFalse", Boolean.FALSE,
                "strTrue", "true",
                "strUpperTrue", "TRUE",
                "strFalse", "false",
                "strOther", "yes",
                "strPaddedTrue", " true ",
                "numberOne", 1
        );

        assertTrue(ConfigMapValues.booleanValue(map, "boolTrue", false));
        assertFalse(ConfigMapValues.booleanValue(map, "boolFalse", true));
        assertTrue(ConfigMapValues.booleanValue(map, "strTrue", false));
        assertTrue(ConfigMapValues.booleanValue(map, "strUpperTrue", false));
        assertFalse(ConfigMapValues.booleanValue(map, "strFalse", true));
        assertFalse(ConfigMapValues.booleanValue(map, "strOther", true));
        assertFalse(ConfigMapValues.booleanValue(map, "strPaddedTrue", true));
        assertFalse(ConfigMapValues.booleanValue(map, "numberOne", true));
    }

    @Test
    void booleanValueFromObjectMatchesNullBooleanStringAndOtherSemantics() {
        assertTrue(ConfigMapValues.booleanValue(null, true));
        assertFalse(ConfigMapValues.booleanValue(null, false));
        assertTrue(ConfigMapValues.booleanValue(Boolean.TRUE, false));
        assertFalse(ConfigMapValues.booleanValue(Boolean.FALSE, true));
        assertTrue(ConfigMapValues.booleanValue("true", false));
        assertTrue(ConfigMapValues.booleanValue("TrUe", false));
        assertFalse(ConfigMapValues.booleanValue("false", true));
        assertFalse(ConfigMapValues.booleanValue("1", true));
        assertFalse(ConfigMapValues.booleanValue(1, true));
    }
}
