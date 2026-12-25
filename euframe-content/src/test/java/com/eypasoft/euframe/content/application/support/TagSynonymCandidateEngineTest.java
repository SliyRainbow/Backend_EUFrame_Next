package com.eypasoft.euframe.content.application.support;

import com.eypasoft.euframe.content.application.port.out.ContentTagPort.TagCoOccurrence;
import com.eypasoft.euframe.content.application.port.out.ContentTagPort.TagPairKey;
import com.eypasoft.euframe.content.api.query.ContentTagView.AliasCandidate;
import com.eypasoft.euframe.content.api.query.ContentTagView.TagSummary;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class TagSynonymCandidateEngineTest {

    @Test
    void discoversLexicalDomainAndCoOccurrenceSynonymsWhilePreventingNumericFalsePositivesAndRespectingExclusions() {
        TagSummary twilightCn = new TagSummary(10L, "暮光闪闪", 280, null, 0);
        TagSummary ziyue = new TagSummary(11L, "紫悦", 95, null, 0);
        TagSummary renpyApostrophe = new TagSummary(20L, "Ren'Py", 64, null, 0);
        TagSummary renpyPlain = new TagSummary(21L, "renpy", 12, null, 0);
        TagSummary g4 = new TagSummary(30L, "小马宝莉G4", 150, null, 0);
        TagSummary g5 = new TagSummary(31L, "小马宝莉G5", 80, null, 0);
        TagSummary anthroCn = new TagSummary(40L, "人类学", 6, null, 0);
        TagSummary anthroEn = new TagSummary(41L, "Anthropology", 5, null, 0);
        TagSummary excludedA = new TagSummary(50L, "云宝黛西", 200, null, 0);
        TagSummary excludedB = new TagSummary(51L, "Rainbow Dash", 60, null, 0);

        List<TagSummary> pool = List.of(
                twilightCn, excludedA, g4, ziyue, g5, renpyApostrophe, excludedB, renpyPlain, anthroCn, anthroEn
        );
        List<TagCoOccurrence> coOccurrences = List.of(
                new TagCoOccurrence(40L, 41L, 4)
        );
        Set<TagPairKey> exclusions = Set.of(new TagPairKey(50L, 51L));

        List<AliasCandidate> results = TagSynonymCandidateEngine.discover(pool, coOccurrences, exclusions, 20);

        // 1. 词形骨架一致：renpy -> Ren'Py
        assertThat(results).anySatisfy(item -> {
            assertThat(item.alias().id()).isEqualTo(21L);
            assertThat(item.canonical().id()).isEqualTo(20L);
            assertThat(item.reasonCode()).isEqualTo(TagSynonymCandidateEngine.REASON_LEXICAL);
        });

        // 2. 社区领域知识簇：紫悦 -> 暮光闪闪（高用量优先作规范标签）
        assertThat(results).anySatisfy(item -> {
            assertThat(item.alias().id()).isEqualTo(11L);
            assertThat(item.canonical().id()).isEqualTo(10L);
            assertThat(item.reasonCode()).isEqualTo(TagSynonymCandidateEngine.REASON_DOMAIN);
        });

        // 3. 中英双语高频共现：Anthropology -> 人类学
        assertThat(results).anySatisfy(item -> {
            assertThat(item.alias().id()).isEqualTo(41L);
            assertThat(item.canonical().id()).isEqualTo(40L);
            assertThat(item.reasonCode()).isEqualTo(TagSynonymCandidateEngine.REASON_CO_OCCURRENCE);
            assertThat(item.sharedArticles()).isEqualTo(4);
        });

        // 4. 世代数字不同（G4 vs G5）绝不误报为同义词
        assertThat(results).noneMatch(item ->
                (item.alias().id() == 30L && item.canonical().id() == 31L)
                        || (item.alias().id() == 31L && item.canonical().id() == 30L));

        // 5. 人工已排除对（云宝黛西 vs Rainbow Dash）不再重复提示
        assertThat(results).noneMatch(item ->
                (item.alias().id() == 51L && item.canonical().id() == 50L)
                        || (item.alias().id() == 50L && item.canonical().id() == 51L));
    }
}
