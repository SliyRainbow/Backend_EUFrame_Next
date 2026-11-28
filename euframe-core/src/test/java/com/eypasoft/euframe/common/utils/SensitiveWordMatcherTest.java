package com.eypasoft.euframe.common.utils;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SensitiveWordMatcherTest {

    @Test
    void emptyWordListReturnsSingletonEmptyMatcher() {
        assertThat(SensitiveWordMatcher.compile(null)).isSameAs(SensitiveWordMatcher.EMPTY);
        assertThat(SensitiveWordMatcher.compile("")).isSameAs(SensitiveWordMatcher.EMPTY);
        assertThat(SensitiveWordMatcher.compile("  \n , ， ")).isSameAs(SensitiveWordMatcher.EMPTY);
        assertThat(SensitiveWordMatcher.EMPTY.isEmpty()).isTrue();
        assertThat(SensitiveWordMatcher.EMPTY.containsSensitiveWord("任意正常文本")).isFalse();
    }

    @Test
    void matchesOverlappingPatternsViaAhoCorasickFailureLinks() {
        SensitiveWordMatcher matcher = SensitiveWordMatcher.compile("he, she, his, hers");

        assertThat(matcher.containsSensitiveWord("ushers")).isTrue();
        assertThat(matcher.containsSensitiveWord("normal words")).isFalse();
    }

    @Test
    void normalizesFullWidthCaseAndZeroWidthCharactersAndCatchesPunctuationBypass() {
        SensitiveWordMatcher matcher = SensitiveWordMatcher.compile("加微信\n赌博\nVIP引流");

        assertThat(matcher.containsSensitiveWord("请加\u200B微\u200D信领福利")).isTrue();
        assertThat(matcher.containsSensitiveWord("线上【赌*博】网站")).isTrue();
        assertThat(matcher.containsSensitiveWord("免费 ＶＩＰ·引-流 教程")).isTrue();
        assertThat(matcher.containsSensitiveWord("正常分享小马同人音乐与插画")).isFalse();
    }

    @Test
    void requireCleanThrowsLocalizedBusinessExceptionWhenMatched() {
        SensitiveWordMatcher matcher = SensitiveWordMatcher.compile("违禁词");

        assertThatCode(() -> matcher.requireClean("干净的评论正文", "评论内容")).doesNotThrowAnyException();
        assertThatThrownBy(() -> matcher.requireClean("包含违-禁-词的内容", "评论内容"))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(400);
                    assertThat(ex.getMessageKey()).isEqualTo("content.sensitive_word_blocked");
                    assertThat(ex.getMessage()).contains("评论内容");
                });
        assertThatThrownBy(() -> matcher.requireAllClean(List.of("日常", "违禁词"), "标签"))
                .isInstanceOf(BusinessException.class);
    }
}
