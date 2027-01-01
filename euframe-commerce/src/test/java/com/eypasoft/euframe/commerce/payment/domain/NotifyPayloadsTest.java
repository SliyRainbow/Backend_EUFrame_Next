package com.eypasoft.euframe.commerce.payment.domain;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NotifyPayloadsTest {

    @Test
    void returnsNullForNullInput() {
        assertThat(NotifyPayloads.copyOf(null)).isNull();
    }

    @Test
    void isolatesCopyFromCallerMutation() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("trade_no", "T-1");
        source.put("money", "12.50");

        Map<String, Object> copy = NotifyPayloads.copyOf(source);
        source.put("trade_no", "T-2");
        source.put("extra", "mutated");
        source.remove("money");

        assertThat(copy)
                .hasSize(2)
                .containsEntry("trade_no", "T-1")
                .containsEntry("money", "12.50");
    }

    @Test
    void returnsUnmodifiableMap() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("trade_no", "T-1");

        Map<String, Object> copy = NotifyPayloads.copyOf(source);

        assertThatThrownBy(() -> copy.put("extra", "value"))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> copy.remove("trade_no"))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(copy::clear)
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void preservesInsertionOrder() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("third", 3);
        source.put("first", 1);
        source.put("second", 2);

        Map<String, Object> copy = NotifyPayloads.copyOf(source);

        assertThat(copy.keySet()).containsExactly("third", "first", "second");
    }

    @Test
    void preservesNullValues() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("trade_no", "T-1");
        source.put("param", null);

        Map<String, Object> copy = NotifyPayloads.copyOf(source);

        assertThat(copy)
                .containsEntry("trade_no", "T-1")
                .containsKey("param");
        assertThat(copy.get("param")).isNull();
    }
}
