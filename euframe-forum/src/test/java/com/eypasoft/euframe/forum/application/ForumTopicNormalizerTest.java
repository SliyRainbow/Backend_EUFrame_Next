package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.forum.application.port.out.ForumTagPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTagPersistencePort.LabelInput;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class ForumTopicNormalizerTest {

    @Test
    void normalizeLabelNameStripsHashesAndWhitespace() {
        assertThat(ForumTopicNormalizer.normalizeLabelName(null)).isNull();
        assertThat(ForumTopicNormalizer.normalizeLabelName("   ")).isNull();
        assertThat(ForumTopicNormalizer.normalizeLabelName(" ###  ")).isNull();
        assertThat(ForumTopicNormalizer.normalizeLabelName(" ## 攻略 ")).isEqualTo("攻略");
    }

    @Test
    void normalizeLabelNameRejectsControlCharsAndExcessLength() {
        assertThatThrownBy(() -> ForumTopicNormalizer.normalizeLabelName("bad\u0007tag"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("话题/标签包含无效控制字符");
        assertThatThrownBy(() -> ForumTopicNormalizer.normalizeLabelName("a".repeat(25)))
                .isInstanceOf(BusinessException.class)
                .hasMessage("话题/标签不能超过 24 字");
    }

    @Test
    void resolveLabelsDeduplicatesTagsAndAllowsNullTagList() {
        ForumTagPersistencePort tags = mock(ForumTagPersistencePort.class);
        List<LabelInput> multiLabels = List.of(
                new LabelInput("TOPIC", "主话题"),
                new LabelInput("TAG", "标签A"),
                new LabelInput("TAG", "标签B")
        );
        List<LabelInput> topicOnly = List.of(new LabelInput("TOPIC", "主话题"));
        when(tags.upsertBatch(multiLabels, 7L)).thenReturn(List.of(10L, 11L, 12L));
        when(tags.upsertBatch(topicOnly, 7L)).thenReturn(List.of(10L));

        assertThat(ForumTopicNormalizer.resolveLabels(tags, 7L, " #主话题 ", List.of("#标签A", "标签A", "  ", "标签B")))
                .containsExactly(10L, 11L, 12L);
        assertThat(ForumTopicNormalizer.resolveLabels(tags, 7L, "主话题", null))
                .containsExactly(10L);
        assertThat(ForumTopicNormalizer.resolveLabels(tags, 7L, "  ", List.of(" ", "###")))
                .isEmpty();

        verify(tags).upsertBatch(multiLabels, 7L);
        verify(tags).upsertBatch(topicOnly, 7L);
        verifyNoMoreInteractions(tags);
    }

    @Test
    void resolveLabelsRejectsMoreThanFiveUniqueTags() {
        ForumTagPersistencePort tags = mock(ForumTagPersistencePort.class);
        assertThatThrownBy(() -> ForumTopicNormalizer.resolveLabels(
                tags, 7L, null, List.of("t1", "t2", "t3", "t4", "t5", "t6")))
                .isInstanceOf(BusinessException.class)
                .hasMessage("标签最多 5 个");
        verifyNoMoreInteractions(tags);
    }

    @Test
    void normalizeCoverAcceptsValidUrlsAndRejectsInvalidOnes() {
        assertThat(ForumTopicNormalizer.normalizeCover(null)).isEmpty();
        assertThat(ForumTopicNormalizer.normalizeCover("   ")).isEmpty();
        assertThat(ForumTopicNormalizer.normalizeCover(" https://cdn.example.com/a.png "))
                .isEqualTo("https://cdn.example.com/a.png");
        assertThat(ForumTopicNormalizer.normalizeCover("http://cdn.example.com/a.png"))
                .isEqualTo("http://cdn.example.com/a.png");
        assertThat(ForumTopicNormalizer.normalizeCover("/api/v1/media/1/content"))
                .isEqualTo("/api/v1/media/1/content");

        assertThatThrownBy(() -> ForumTopicNormalizer.normalizeCover("//evil.example.com/a.png"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("封面图片地址无效");
        assertThatThrownBy(() -> ForumTopicNormalizer.normalizeCover("/bad\\path.png"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("封面图片地址无效");
        assertThatThrownBy(() -> ForumTopicNormalizer.normalizeCover("javascript:alert(1)"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("封面图片地址无效");
        assertThatThrownBy(() -> ForumTopicNormalizer.normalizeCover("https://example.com/" + "a".repeat(500)))
                .isInstanceOf(BusinessException.class)
                .hasMessage("封面图片地址无效");
    }
}
