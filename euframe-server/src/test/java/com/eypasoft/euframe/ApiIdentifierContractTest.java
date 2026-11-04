package com.eypasoft.euframe;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

/** IDs must survive JSON/JavaScript even when PostgreSQL allocates beyond 2^53. */
class ApiIdentifierContractTest {
    @Test
    void allIdentifierFieldsInPublicRecordProjectionsSerializeAsStrings() throws Exception {
        var roots = List.of(
                com.eypasoft.euframe.content.application.query.ContentAdministrationView.class,
                com.eypasoft.euframe.content.application.query.ContentTaxonomyView.class,
                com.eypasoft.euframe.content.application.query.ContentSearchView.class,
                com.eypasoft.euframe.content.application.query.ContentTagView.class,
                com.eypasoft.euframe.forum.application.query.ForumAdministrationView.class,
                com.eypasoft.euframe.forum.application.query.ForumSearchView.class,
                com.eypasoft.euframe.moderation.application.query.ReportView.class,
                com.eypasoft.euframe.user.dto.GrowthRuleDTO.class,
                com.eypasoft.euframe.recommendation.engine.application.query.RecommendationExplanationView.class,
                com.eypasoft.euframe.recommendation.feedback.application.query.RecommendationFeedbackView.class,
                com.eypasoft.euframe.recommendation.interest.application.query.InterestView.class);
        var mapper = new ObjectMapper().findAndRegisterModules();
        int verified = 0;
        for (Class<?> root : roots) {
            for (Class<?> type : root.getDeclaredClasses()) {
                if (!type.isRecord()) continue;
                var components = type.getRecordComponents();
                Object[] values = new Object[components.length];
                Class<?>[] types = new Class<?>[components.length];
                for (int index = 0; index < components.length; index++) {
                    types[index] = components[index].getType();
                    values[index] = sample(types[index]);
                }
                var value = type.getDeclaredConstructor(types).newInstance(values);
                var json = mapper.readTree(mapper.writeValueAsString(value));
                for (var field : components) {
                    if (!field.getName().matches("id|.*Id|handledBy")) continue;
                    if (field.getType() != long.class && field.getType() != Long.class) continue;
                    assertThat(json.path(field.getName()).isTextual()).as(type.getName() + "." + field.getName()).isTrue();
                    assertThat(json.path(field.getName()).asText()).isEqualTo(Long.toString(Long.MAX_VALUE));
                    verified++;
                }
            }
        }
        assertThat(verified).isGreaterThan(20);
    }

    private Object sample(Class<?> type) {
        if (type == long.class || type == Long.class) return Long.MAX_VALUE;
        if (type == int.class || type == Integer.class) return 1;
        if (type == double.class || type == Double.class) return 1.0;
        if (type == boolean.class || type == Boolean.class) return true;
        if (type == String.class) return "probe";
        if (List.class.isAssignableFrom(type)) return List.of();
        if (java.util.Map.class.isAssignableFrom(type)) return java.util.Map.of();
        if (type.isEnum()) return type.getEnumConstants()[0];
        return null;
    }
}
