package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.api.ForumImageCatalog;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;
import com.eypasoft.euframe.content.application.port.out.OwnedMediaAssetReader;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JdbcOwnedMediaAssetReaderTest {

    @Test
    @SuppressWarnings("unchecked")
    void findOwnedDefersUsageProbesUntilAfterPaginationAndUsesIlikeForFilenameKeyword() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());
        JdbcOwnedMediaAssetReader reader = new JdbcOwnedMediaAssetReader(jdbc);

        reader.findOwned(new OwnedMediaAssetReader.Query(
                42L,
                List.of(MediaKind.IMAGE),
                MediaAssetStatus.READY,
                " 100%_Cover ",
                77L,
                false,
                null,
                20));

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> paramsCaptor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).query(sqlCaptor.capture(), paramsCaptor.capture(), any(RowMapper.class));

        String sql = sqlCaptor.getValue();
        int cteStart = sql.indexOf("WITH page AS MATERIALIZED (");
        int outerSelect = sql.indexOf("\nSELECT ", cteStart);
        int outerFrom = sql.indexOf("FROM page asset", outerSelect);
        assertThat(cteStart).isGreaterThanOrEqualTo(0);
        assertThat(outerSelect).isGreaterThan(cteStart);
        assertThat(outerFrom).isGreaterThan(outerSelect);

        String cteBody = sql.substring(cteStart, outerSelect);
        String outerQuery = sql.substring(outerSelect);
        int limitPos = cteBody.indexOf("LIMIT :limit");
        int inUsePos = outerQuery.indexOf("AS in_use");
        int usedInArticlePos = outerQuery.indexOf("AS used_in_article");

        assertThat(limitPos).isGreaterThan(0);
        assertThat(inUsePos).isGreaterThan(0);
        assertThat(usedInArticlePos).isGreaterThan(inUsePos);
        assertThat(cteBody).doesNotContain("content.article_media");
        assertThat(cteBody).doesNotContain("commerce.product_media_asset");
        assertThat(cteBody).contains("asset.original_filename ILIKE :keywordPattern ESCAPE '\\'");
        assertThat(cteBody).doesNotContain("LOWER(COALESCE(asset.original_filename");
        assertThat(outerQuery).contains("ORDER BY asset.created_at DESC, asset.id DESC");
        assertThat(paramsCaptor.getValue().getValue("keywordPattern")).isEqualTo("%100\\%\\_Cover%");
        assertThat(paramsCaptor.getValue().getValue("scopedArticleId")).isEqualTo(77L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void findTopicImagesDefersUsageProbesUntilAfterPagination() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());
        JdbcOwnedMediaAssetReader reader = new JdbcOwnedMediaAssetReader(jdbc);

        reader.findTopicImages(100L, 42L, ForumImageCatalog.Scope.TOPIC, "banner", null, 15);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sqlCaptor.capture(), any(MapSqlParameterSource.class), any(RowMapper.class));

        String sql = sqlCaptor.getValue();
        int limitPos = sql.indexOf("LIMIT :limit");
        assertThat(sql).contains("WITH page AS MATERIALIZED (");
        assertThat(sql.indexOf("AS in_use")).isGreaterThan(limitPos);
        assertThat(sql.indexOf("false AS used_in_article")).isGreaterThan(limitPos);
        assertThat(sql).contains("asset.original_filename ILIKE :keywordPattern ESCAPE '\\'");
    }
}
