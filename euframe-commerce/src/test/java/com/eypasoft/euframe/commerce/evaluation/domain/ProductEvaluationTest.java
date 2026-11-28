package com.eypasoft.euframe.commerce.evaluation.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductEvaluationTest {

    private static final Instant NOW = Instant.parse("2026-09-24T08:00:00Z");

    private static ProductEvaluation submitted(int score, String content) {
        return ProductEvaluation.submit(1L, 11L, 21L, score, content, EvaluationImages.none(), false, NOW);
    }

    @Test
    void acceptsOneToFiveStarsOnly() {
        assertThat(submitted(1, null).score()).isEqualTo(1);
        assertThat(submitted(5, null).score()).isEqualTo(5);

        assertThatThrownBy(() -> submitted(0, null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> submitted(6, null)).isInstanceOf(BusinessException.class);
    }

    @Test
    void storesBlankTextAsNoTextSoTheDatabaseNeverSeesWhitespace() {
        // 只打星不写字是常态；一串空白与"没写"是一回事，库里的 CHECK 也不接受空白
        assertThat(submitted(5, "   ").content()).isNull();
        assertThat(submitted(5, "  很可爱  ").content()).isEqualTo("很可爱");
    }

    @Test
    void rejectsOverlongText() {
        String tooLong = "好".repeat(ProductEvaluation.CONTENT_MAX_LENGTH + 1);

        assertThatThrownBy(() -> submitted(5, tooLong))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("评价内容过长");
    }

    @Test
    void mapsStarsToThreeSentimentBands() {
        assertThat(submitted(5, null).sentiment()).isEqualTo(EvaluationSentiment.POSITIVE);
        assertThat(submitted(4, null).sentiment()).isEqualTo(EvaluationSentiment.POSITIVE);
        assertThat(submitted(3, null).sentiment()).isEqualTo(EvaluationSentiment.NEUTRAL);
        assertThat(submitted(2, null).sentiment()).isEqualTo(EvaluationSentiment.NEGATIVE);
        assertThat(submitted(1, null).sentiment()).isEqualTo(EvaluationSentiment.NEGATIVE);
    }

    @Test
    void letsTheMerchantReplyExactlyOnce() {
        ProductEvaluation evaluation = submitted(2, "发货太慢");

        evaluation.reply("  抱歉，已经催了快递  ", NOW);

        assertThat(evaluation.reply().content()).isEqualTo("抱歉，已经催了快递");
        // 买家看过之后再改写回复，等于事后修改一场已经发生的对话
        assertThatThrownBy(() -> evaluation.reply("改一下措辞", NOW))
                .isInstanceOf(BusinessException.class)
                .extracting(error -> ((BusinessException) error).getStatus())
                .isEqualTo(409);
    }

    @Test
    void refusesAnEmptyReply() {
        assertThatThrownBy(() -> submitted(5, null).reply("  ", NOW))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("回复内容不能为空");
    }

    @Test
    void hidingNeedsAReasonAndCanBeUndone() {
        ProductEvaluation evaluation = submitted(1, "广告内容");

        assertThatThrownBy(() -> evaluation.hide(99L, " ", NOW))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("必须填写理由");

        evaluation.hide(99L, "广告引流", NOW);
        assertThat(evaluation.isVisible()).isFalse();
        assertThat(evaluation.hiding().hiddenBy()).isEqualTo(99L);

        evaluation.unhide();
        assertThat(evaluation.isVisible()).isTrue();
        assertThat(evaluation.hiding()).isNull();
    }

    @Test
    void rejectsHidingTwiceAndUnhidingWhatIsVisible() {
        ProductEvaluation evaluation = submitted(1, "广告内容");
        evaluation.hide(99L, "广告引流", NOW);

        assertThatThrownBy(() -> evaluation.hide(99L, "再屏蔽一次", NOW)).isInstanceOf(BusinessException.class);
        evaluation.unhide();
        assertThatThrownBy(evaluation::unhide).isInstanceOf(BusinessException.class);
    }

    @Test
    void anImportedEvaluationHasNoOrderLine() {
        ProductEvaluation imported = ProductEvaluation.rehydrate(7L, 1L, null, 21L, 5, null,
                new EvaluationImages(List.of()), false, false, NOW, null, null);

        assertThat(imported.isImported()).isTrue();
        assertThat(submitted(5, null).isImported()).isFalse();
    }

    // ------------------------------------------------------------------
    // 系统默认好评
    // ------------------------------------------------------------------

    private static ProductEvaluation systemDefault(int score, String content, List<String> images, boolean anonymous) {
        return ProductEvaluation.rehydrate(8L, 1L, null, 21L, score, content,
                new EvaluationImages(images), anonymous, true, NOW, null, null);
    }

    @Test
    void submittedEvaluationsAreAlwaysWrittenByTheBuyer() {
        assertThat(submitted(5, "很好").systemDefault()).isFalse();
    }

    @Test
    void aSystemDefaultIsFiveStarsWithNothingOnlyABuyerWouldAdd() {
        assertThat(systemDefault(5, null, List.of(), false).systemDefault()).isTrue();

        // 与 V61 的 CHECK 同一条规则：文字、晒图、匿名都是买家才会有的东西；默认好评恒为好评
        assertThatThrownBy(() -> systemDefault(5, "系统默认好评", List.of(), false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> systemDefault(4, null, List.of(), false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> systemDefault(5, null, List.of("https://cdn.example.com/a.jpg"), false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> systemDefault(5, null, List.of(), true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aSystemDefaultCannotBeRepliedTo() {
        ProductEvaluation evaluation = systemDefault(5, null, List.of(), false);

        // 买家什么也没说，回复无从谈起；放行的话它会永远挂在商户的「待回复」里
        assertThatThrownBy(() -> evaluation.reply("谢谢支持", NOW))
                .isInstanceOf(BusinessException.class)
                .extracting(error -> ((BusinessException) error).getStatus()).isEqualTo(409);
        assertThat(evaluation.reply()).isNull();
    }
}
