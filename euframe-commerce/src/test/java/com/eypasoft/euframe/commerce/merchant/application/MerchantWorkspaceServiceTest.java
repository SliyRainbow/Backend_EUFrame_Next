package com.eypasoft.euframe.commerce.merchant.application;

import com.eypasoft.euframe.commerce.merchant.domain.Merchant;
import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MerchantWorkspaceServiceTest {

    private static final long MERCHANT = 11L;
    private static final long OWNER = 21L;
    private static final long OUTSIDER = 99L;

    // ------------------------------------------------------------------
    // 身份解析：一家店只有店主一个账号
    // ------------------------------------------------------------------

    @Test
    void findMineReturnsEmptyForSomeoneWhoHasNoShop() {
        // 没有店是一个正常状态，不是错误：前端据此决定显示「申请入驻」
        assertThat(new MerchantStorageStub(MERCHANT, OWNER).workspace().findMine(OUTSIDER)).isEmpty();
    }

    @Test
    void requireMerchantRejectsSomeoneWithoutAShopWith403() {
        // 被拒的是整个后台而不是某个具体对象，所以是 403 而不是商户侧惯用的 404
        assertThatThrownBy(() -> new MerchantStorageStub(MERCHANT, OWNER).workspace().requireMerchant(OUTSIDER))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(403))
                .hasMessageContaining("还没有开店");
    }

    @Test
    void theOwnerIsTheOnlyAccountOfTheShop() {
        MerchantWorkspaceService service = new MerchantStorageStub(MERCHANT, OWNER).workspace();

        assertThat(service.requireActiveMerchant(OWNER).id()).isEqualTo(MERCHANT);
        assertThat(service.findMine(OWNER).orElseThrow().merchant().ownerUserId()).isEqualTo(OWNER);
    }

    @Test
    void aSuspendedShopCanStillBeViewedButNotOperated() {
        MerchantWorkspaceService service = new MerchantStorageStub(MERCHANT, OWNER, MerchantStatus.SUSPENDED).workspace();

        // 能进后台看到「已停用」，否则店主只会看到一个无解的错误
        assertThat(service.requireMerchant(OWNER).isActive()).isFalse();

        // 但不能再经营
        assertThatThrownBy(() -> service.requireActiveMerchant(OWNER))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不可经营");
    }

    // ------------------------------------------------------------------
    // 改店铺资料
    // ------------------------------------------------------------------

    @Test
    void theOwnerCanRenameTheShop() {
        MerchantStorageStub merchants = new MerchantStorageStub(MERCHANT, OWNER);
        MerchantWorkspaceService service = merchants.workspace();

        Merchant updated = service.updateProfile(OWNER, "夜流的小铺", "手作周边", "https://cdn/logo.png").merchant();

        assertThat(updated.displayName()).isEqualTo("夜流的小铺");
        assertThat(updated.summary()).isEqualTo("手作周边");
        // 真的存下去了，而不是只改了返回值
        assertThat(service.requireMerchant(OWNER).displayName()).isEqualTo("夜流的小铺");
    }

    @Test
    void someoneWithoutAShopCannotEditAnyShop() {
        MerchantWorkspaceService service = new MerchantStorageStub(MERCHANT, OWNER).workspace();

        assertThatThrownBy(() -> service.updateProfile(OUTSIDER, "改个名", null, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("还没有开店");
    }

    @Test
    void aSuspendedShopCannotEditItsProfile() {
        MerchantWorkspaceService service = new MerchantStorageStub(MERCHANT, OWNER, MerchantStatus.SUSPENDED).workspace();

        assertThatThrownBy(() -> service.updateProfile(OWNER, "改个名", null, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不可经营");
    }

    @Test
    void anEmptyShopNameIsRejected() {
        MerchantWorkspaceService service = new MerchantStorageStub(MERCHANT, OWNER).workspace();

        assertThatThrownBy(() -> service.updateProfile(OWNER, "   ", null, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("店铺名称不能为空");
    }

    @Test
    void blankOptionalFieldsBecomeNullRatherThanEmptyStrings() {
        // 空白字符串与「没填」在展示层是两件事，存成 null 才能让前端只判一次
        MerchantWorkspaceService service = new MerchantStorageStub(MERCHANT, OWNER).workspace();

        Merchant updated = service.updateProfile(OWNER, "小铺", "   ", "").merchant();

        assertThat(updated.summary()).isNull();
        assertThat(updated.logoUrl()).isNull();
    }

    // ------------------------------------------------------------------
    // 店铺头像
    // ------------------------------------------------------------------

    @Test
    void theShopShowsItsOwnersAvatarUntilItSetsItsOwn() {
        MerchantStorageStub merchants = new MerchantStorageStub(MERCHANT, OWNER);
        IdentityAccountDirectory accounts = mock(IdentityAccountDirectory.class);
        when(accounts.findByIds(Set.of(OWNER))).thenReturn(Map.of(OWNER, new IdentityAccountView(
                OWNER, "owner", "店主", "https://cdn.example.com/owner.png", null, "USER", 1, 1L, 1)));
        MerchantWorkspaceService service = new MerchantWorkspaceService(merchants,
                new MerchantDirectory(merchants, accounts));

        assertThat(service.findMine(OWNER).orElseThrow().avatarUrl()).isEqualTo("https://cdn.example.com/owner.png");

        // 站内上传返回的同源路径照收；设了之后以店铺自己的为准
        MerchantWorkspaceService.Workspace updated =
                service.updateProfile(OWNER, "小铺", null, "/api/content/media-assets/9001/content");
        assertThat(updated.avatarUrl()).isEqualTo("/api/content/media-assets/9001/content");
        assertThat(updated.merchant().logoUrl()).isEqualTo("/api/content/media-assets/9001/content");
    }

    @Test
    void anUnsafeShopAvatarIsRejected() {
        // 店铺头像出现在每个买家看的商品页上：脚本协议、非 https 的外站地址一律拒收（与用户头像同一口径）
        MerchantWorkspaceService service = new MerchantStorageStub(MERCHANT, OWNER).workspace();

        for (String unsafe : List.of("javascript:alert(1)", "http://tracker.example.com/pixel.png")) {
            assertThatThrownBy(() -> service.updateProfile(OWNER, "小铺", null, unsafe))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("头像 URL 不安全");
        }
    }
}
