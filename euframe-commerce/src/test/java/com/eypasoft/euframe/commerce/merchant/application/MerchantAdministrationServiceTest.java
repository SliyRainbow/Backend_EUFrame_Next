package com.eypasoft.euframe.commerce.merchant.application;

import com.eypasoft.euframe.commerce.application.port.in.AdministerMerchantUseCase.MerchantAdminView;
import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MerchantAdministrationServiceTest {

    private static final long MERCHANT = 11L;
    private static final long SHOPKEEPER = 31L;
    private static final long ADMIN = 1L;

    private MerchantStorageStub merchants;
    private MerchantAdministrationService service;

    @BeforeEach
    void setUp() {
        merchants = new MerchantStorageStub(MERCHANT, SHOPKEEPER).withShop(12L, 32L, MerchantStatus.SUSPENDED);
        IdentityAccountDirectory accounts = mock(IdentityAccountDirectory.class);
        when(accounts.findByIds(anyCollection())).thenReturn(Map.of(
                SHOPKEEPER, account(SHOPKEEPER, "店主小林"),
                ADMIN, account(ADMIN, "运营")));
        service = new MerchantAdministrationService(merchants, new MerchantDirectory(merchants, accounts), accounts);
    }

    private static IdentityAccountView account(long id, String nickname) {
        return new IdentityAccountView(id, "user" + id, nickname, "https://cdn.eqmemory.cn/u" + id + ".png",
                null, "USER", 1, 1L, 1);
    }

    @Test
    void theListShowsOwnerTierAndCommission() {
        MerchantAdminView first = service.list(null, new PageWindow(0, 20)).content().getLast();

        assertThat(first.id()).isEqualTo(MERCHANT);
        assertThat(first.ownerName()).isEqualTo("店主小林");
        assertThat(first.ownerAvatarUrl()).isEqualTo("https://cdn.eqmemory.cn/u" + SHOPKEEPER + ".png");
        assertThat(first.tierName()).isEqualTo("标准商户");
        assertThat(first.commissionRate()).isEqualByComparingTo("0.05");
        // 按状态筛：只剩被暂停的那家
        assertThat(service.list(MerchantStatus.SUSPENDED, new PageWindow(0, 20)).content())
                .extracting(MerchantAdminView::id).containsExactly(12L);
    }

    @Test
    void suspendingLeavesARecordOfWhoAndWhy() {
        MerchantAdminView suspended = service.suspend(MERCHANT, ADMIN, "售卖仿冒周边");

        assertThat(suspended.status()).isEqualTo(MerchantStatus.SUSPENDED);
        assertThat(service.events(MERCHANT)).singleElement().satisfies(event -> {
            assertThat(event.action()).isEqualTo("SUSPEND");
            assertThat(event.fromValue()).isEqualTo("ACTIVE");
            assertThat(event.toValue()).isEqualTo("SUSPENDED");
            assertThat(event.actorName()).isEqualTo("运营");
            assertThat(event.reason()).isEqualTo("售卖仿冒周边");
        });
    }

    @Test
    void aSuspensionWithoutAReasonChangesNothing() {
        assertThatThrownBy(() -> service.suspend(MERCHANT, ADMIN, " "))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("原因");
        assertThat(service.get(MERCHANT).status()).isEqualTo(MerchantStatus.ACTIVE);
        assertThat(service.events(MERCHANT)).isEmpty();
    }

    @Test
    void reactivatingAndClosingFollowTheLifecycle() {
        assertThat(service.reactivate(12L, ADMIN, null).status()).isEqualTo(MerchantStatus.ACTIVE);
        assertThat(service.close(12L, ADMIN, "店主申请退出").status()).isEqualTo(MerchantStatus.CLOSED);

        // 关了就是终态
        assertThatThrownBy(() -> service.reactivate(12L, ADMIN, null))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(409));
        assertThat(service.events(12L)).extracting(event -> event.action()).containsExactly("REACTIVATE", "CLOSE");
    }

    @Test
    void changingTheTierRecordsTheOldAndNewCodes() {
        MerchantAdminView premium = service.changeTier(MERCHANT, ADMIN, "PREMIUM", "年度优选");

        assertThat(premium.tierCode()).isEqualTo("PREMIUM");
        assertThat(premium.commissionRate()).isEqualByComparingTo("0.03");
        assertThat(service.events(MERCHANT)).singleElement().satisfies(event -> {
            assertThat(event.action()).isEqualTo("CHANGE_TIER");
            assertThat(event.fromValue()).isEqualTo("STANDARD");
            assertThat(event.toValue()).isEqualTo("PREMIUM");
        });
    }

    @Test
    void anUnknownTierOrShopIsRejected() {
        assertThatThrownBy(() -> service.changeTier(MERCHANT, ADMIN, "GOLD", null))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(400));
        assertThatThrownBy(() -> service.suspend(999L, ADMIN, "不存在的店"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(404));
        assertThatThrownBy(() -> service.events(999L))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(404));
    }

    @Test
    void theTiersAreOfferedForSelection() {
        assertThat(service.tiers()).extracting(tier -> tier.code()).containsExactly("STANDARD", "PREMIUM");
    }
}
