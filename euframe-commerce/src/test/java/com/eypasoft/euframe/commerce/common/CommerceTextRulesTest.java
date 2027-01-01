package com.eypasoft.euframe.commerce.common;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CommerceTextRulesTest {

    private static final String KEY = "commerce.test.field_required";
    private static final String MESSAGE = "请填写内容";

    @Test
    void requireTextRejectsNull() {
        assertThatThrownBy(() -> CommerceTextRules.requireText(null, 10, KEY, MESSAGE))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException business = (BusinessException) ex;
                    assertThat(business.getStatus()).isEqualTo(400);
                    assertThat(business.getMessageKey()).isEqualTo(KEY);
                    assertThat(business.getMessage()).isEqualTo(MESSAGE);
                });
    }

    @Test
    void requireTextRejectsEmptyAndWhitespaceOnly() {
        for (String blank : new String[]{"", "   ", "\t\r\n", "\u3000\u3000"}) {
            assertThatThrownBy(() -> CommerceTextRules.requireText(blank, 10, KEY, MESSAGE))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> {
                        BusinessException business = (BusinessException) ex;
                        assertThat(business.getStatus()).isEqualTo(400);
                        assertThat(business.getMessageKey()).isEqualTo(KEY);
                        assertThat(business.getMessage()).isEqualTo(MESSAGE);
                    });
        }
    }

    @Test
    void requireTextStripsLeadingAndTrailingWhitespace() {
        assertThat(CommerceTextRules.requireText("  \u3000顺丰速运\t\n ", 10, KEY, MESSAGE))
                .isEqualTo("顺丰速运");
    }

    @Test
    void requireTextAllowsExactMaxLengthAfterStripping() {
        String exact = "a".repeat(10);
        assertThat(CommerceTextRules.requireText("  " + exact + "  ", 10, KEY, MESSAGE))
                .isEqualTo(exact);
    }

    @Test
    void requireTextRejectsOverflowWithFormattedMessage() {
        String overflow = "a".repeat(11);
        assertThatThrownBy(() -> CommerceTextRules.requireText(overflow, 10, KEY, MESSAGE))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException business = (BusinessException) ex;
                    assertThat(business.getStatus()).isEqualTo(400);
                    assertThat(business.getMessageKey()).isEqualTo(KEY);
                    assertThat(business.getMessage()).isEqualTo(MESSAGE + "（最多 10 字）");
                });
    }
}
