package com.eypasoft.euframe.commerce.settlement.domain;

import com.eypasoft.euframe.commerce.domain.PayoutMethod;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PayoutAccountTest {

    @Test
    void aBankCardNumberIsStoredWithoutTheSpacesPeopleTypeIntoIt() {
        PayoutAccount card = new PayoutAccount(PayoutMethod.BANK_CARD, "  张三 ", "6222 0202 0000 6789",
                " 招商银行杭州分行 ");

        assertThat(card.holderName()).isEqualTo("张三");
        assertThat(card.accountNo()).isEqualTo("6222020200006789");
        assertThat(card.bankName()).isEqualTo("招商银行杭州分行");
        // 打码露的是真正的后四位
        assertThat(card.accountMask()).isEqualTo("**** 6789");
    }

    @Test
    void aBankCardNeedsItsBankButAnAlipayAccountDropsIt() {
        assertThatThrownBy(() -> new PayoutAccount(PayoutMethod.BANK_CARD, "张三", "6222020200006789", " "))
                .isInstanceOf(BusinessException.class).hasMessageContaining("开户行");

        PayoutAccount alipay = new PayoutAccount(PayoutMethod.ALIPAY, "张三", "zhangsan@example.com", "招商银行");
        assertThat(alipay.bankName()).isNull();
        assertThat(alipay.accountMask()).isEqualTo("**** .com");
    }

    @Test
    void holderAndAccountAreRequiredAndAnAccountNeedsAtLeastFourCharacters() {
        assertThatThrownBy(() -> new PayoutAccount(PayoutMethod.ALIPAY, " ", "13800000000", null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("户名");
        assertThatThrownBy(() -> new PayoutAccount(PayoutMethod.ALIPAY, "张三", null, null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("收款账号");
        assertThatThrownBy(() -> new PayoutAccount(PayoutMethod.ALIPAY, "张三", "1 2 3", null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("格式");
        assertThatThrownBy(() -> new PayoutAccount(PayoutMethod.ALIPAY, "张".repeat(61), "13800000000", null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("最多 60 字");
    }

    @Test
    void theHolderShowsOnlyItsFirstCharacter() {
        assertThat(PayoutAccount.maskHolder("张三丰")).isEqualTo("张**");
        assertThat(PayoutAccount.maskHolder("李")).isEqualTo("李*");
        // 按字符而不是按 UTF-16 码元打码：生僻字不会被劈成半个
        assertThat(PayoutAccount.maskHolder("𠀋三")).isEqualTo("𠀋*");
    }
}
