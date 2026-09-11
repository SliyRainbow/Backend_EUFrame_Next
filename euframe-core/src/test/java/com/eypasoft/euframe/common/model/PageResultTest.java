package com.eypasoft.euframe.common.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PageResultTest {

    @Test
    void preservesSpringPageCompatibleJsonFieldsWithoutSpringDataDependency() throws Exception {
        PageResult<String> page = new PageResult<>(List.of("value"), 3, 2, 0, 2,
                true, false, false, 1);

        JsonNode json = new ObjectMapper().readTree(new ObjectMapper().writeValueAsString(page));

        assertThat(json.get("content").get(0).asText()).isEqualTo("value");
        assertThat(json.get("totalElements").asLong()).isEqualTo(3);
        assertThat(json.get("totalPages").asInt()).isEqualTo(2);
        assertThat(json.get("number").asInt()).isZero();
        assertThat(json.get("size").asInt()).isEqualTo(2);
        assertThat(json.get("numberOfElements").asInt()).isEqualTo(1);
    }
}
