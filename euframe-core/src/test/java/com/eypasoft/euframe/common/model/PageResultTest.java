package com.eypasoft.euframe.common.model;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PageResultTest {

    @Test
    void deepPagesAreRejectedWithoutIntegerOverflowAndTotalsStayAccurate() {
        var window = new PageWindow(Integer.MAX_VALUE, 100);
        org.junit.jupiter.api.Assertions.assertThrows(com.eypasoft.euframe.common.exception.BusinessException.class, window::offset);
        assertThat(new PageWindow(100, 100).offset()).isEqualTo(10000);
        var empty = PageResult.of(java.util.List.of(), new PageWindow(2, 20), 21);
        org.junit.jupiter.api.Assertions.assertTrue(empty.last());
        org.junit.jupiter.api.Assertions.assertFalse(empty.first());
        org.junit.jupiter.api.Assertions.assertEquals(2, empty.totalPages());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> new PageWindow(0, 0));
    }

    @Test
    void emptyPageKeepsItsRequestedPosition() {
        assertThat(PageResult.empty(0, 20).first()).isTrue();
        var later = PageResult.empty(2, 20);
        assertThat(later.number()).isEqualTo(2);
        assertThat(later.first()).isFalse();
        assertThat(later.last()).isTrue();
    }

    @Test
    void preservesSpringPageCompatibleJsonFieldsWithoutSpringDataDependency() throws Exception {
        PageResult<String> page = new PageResult<>(List.of("value"), 3, 2, 0, 2,
                true, false, false, 1);

        JsonNode json = JsonMapper.builder().build().readTree(JsonMapper.builder().build().writeValueAsString(page));

        assertThat(json.get("content").get(0).asText()).isEqualTo("value");
        assertThat(json.get("totalElements").asLong()).isEqualTo(3);
        assertThat(json.get("totalPages").asInt()).isEqualTo(2);
        assertThat(json.get("number").asInt()).isZero();
        assertThat(json.get("size").asInt()).isEqualTo(2);
        assertThat(json.get("numberOfElements").asInt()).isEqualTo(1);
    }
}
