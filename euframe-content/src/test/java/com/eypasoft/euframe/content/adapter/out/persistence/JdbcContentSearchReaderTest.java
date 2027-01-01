package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.ContentPolicyTestFixture;
import com.eypasoft.euframe.content.adapter.out.persistence.JdbcContentSearchReader.ResolvedTagFilter;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.sql.ResultSet;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class JdbcContentSearchReaderTest {

    @Test
    void returnsEmptyPresentFilterWithoutQueryingDatabaseWhenInputsAreEmptyOrNull() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        JdbcContentSearchReader reader = new JdbcContentSearchReader(jdbc, ContentPolicyTestFixture.allowingReads());

        Optional<ResolvedTagFilter> emptyLists = reader.resolveTagFilter(List.of(), List.of());
        Optional<ResolvedTagFilter> nullInputs = reader.resolveTagFilter(null, null);
        Optional<ResolvedTagFilter> blankInputs = reader.resolveTagFilter(Arrays.asList(" ", null), List.of("   "));

        assertThat(emptyLists).contains(new ResolvedTagFilter(Set.of(), Set.of()));
        assertThat(nullInputs).contains(new ResolvedTagFilter(Set.of(), Set.of()));
        assertThat(blankInputs).contains(new ResolvedTagFilter(Set.of(), Set.of()));
        verifyNoInteractions(jdbc);
    }

    @Test
    void mergesAliasesAndPreservesDeterministicIterationOrder() {
        NamedParameterJdbcTemplate jdbc = mockJdbcTagResolution(Map.of(
                "alias_a1", 10L,
                "alias_a2", 10L,
                "tag_b", 20L,
                "tag_c", 30L,
                "exc_alias_1", 40L,
                "exc_alias_2", 40L,
                "exc_b", 50L
        ));
        JdbcContentSearchReader reader = new JdbcContentSearchReader(jdbc, ContentPolicyTestFixture.allowingReads());

        Optional<ResolvedTagFilter> resolved = reader.resolveTagFilter(
                List.of("Tag_B", " alias_a1 ", "alias_a2", "tag_c"),
                List.of("exc_b", "EXC_ALIAS_1", "exc_alias_2")
        );

        assertThat(resolved).isPresent();
        assertThat(resolved.get().includeTagIds()).containsExactly(20L, 10L, 30L);
        assertThat(resolved.get().excludeTagIds()).containsExactly(50L, 40L);
    }

    @Test
    void returnsEmptyWhenAnyIncludeTagIsUnknown() {
        NamedParameterJdbcTemplate jdbc = mockJdbcTagResolution(Map.of(
                "known_inc", 10L,
                "known_exc", 20L
        ));
        JdbcContentSearchReader reader = new JdbcContentSearchReader(jdbc, ContentPolicyTestFixture.allowingReads());

        Optional<ResolvedTagFilter> resolved = reader.resolveTagFilter(
                List.of("known_inc", "unknown_inc"),
                List.of("known_exc")
        );

        assertThat(resolved).isEmpty();
    }

    @Test
    void ignoresUnknownExcludeTagsWhileResolvingKnownTags() {
        NamedParameterJdbcTemplate jdbc = mockJdbcTagResolution(Map.of(
                "tag_a", 10L,
                "exc_known", 30L
        ));
        JdbcContentSearchReader reader = new JdbcContentSearchReader(jdbc, ContentPolicyTestFixture.allowingReads());

        Optional<ResolvedTagFilter> resolvedWithInclude = reader.resolveTagFilter(
                List.of("tag_a"),
                List.of("unknown_exc", "exc_known")
        );
        Optional<ResolvedTagFilter> resolvedOnlyUnknownExclude = reader.resolveTagFilter(
                List.of(),
                List.of("unknown_exc")
        );

        assertThat(resolvedWithInclude).isPresent();
        assertThat(resolvedWithInclude.get().includeTagIds()).containsExactly(10L);
        assertThat(resolvedWithInclude.get().excludeTagIds()).containsExactly(30L);
        assertThat(resolvedOnlyUnknownExclude).isPresent();
        assertThat(resolvedOnlyUnknownExclude.get().includeTagIds()).isEmpty();
        assertThat(resolvedOnlyUnknownExclude.get().excludeTagIds()).isEmpty();
    }

    @Test
    void returnsEmptyWhenIncludeAndExcludeOverlapAfterCanonicalAliasResolution() {
        NamedParameterJdbcTemplate jdbc = mockJdbcTagResolution(Map.of(
                "alias_a", 10L,
                "canonical_a", 10L,
                "tag_b", 20L
        ));
        JdbcContentSearchReader reader = new JdbcContentSearchReader(jdbc, ContentPolicyTestFixture.allowingReads());

        Optional<ResolvedTagFilter> resolved = reader.resolveTagFilter(
                List.of("tag_b", "alias_a"),
                List.of("canonical_a")
        );

        assertThat(resolved).isEmpty();
    }

    private static NamedParameterJdbcTemplate mockJdbcTagResolution(Map<String, Long> tagToCanonicalId) {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        doAnswer(invocation -> {
            MapSqlParameterSource params = invocation.getArgument(1);
            RowCallbackHandler handler = invocation.getArgument(2);
            @SuppressWarnings("unchecked")
            List<String> requested = (List<String>) params.getValue("tags");
            if (requested != null) {
                for (String tag : requested) {
                    Long canonicalId = tagToCanonicalId.get(tag);
                    if (canonicalId == null) continue;
                    ResultSet rs = mock(ResultSet.class);
                    when(rs.getString("normalized_name")).thenReturn(tag);
                    when(rs.getLong("canonical_id")).thenReturn(canonicalId);
                    handler.processRow(rs);
                }
            }
            return null;
        }).when(jdbc).query(anyString(), any(MapSqlParameterSource.class), any(RowCallbackHandler.class));
        return jdbc;
    }
}
