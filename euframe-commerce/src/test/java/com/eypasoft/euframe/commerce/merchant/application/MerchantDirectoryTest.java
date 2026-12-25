package com.eypasoft.euframe.commerce.merchant.application;

import com.eypasoft.euframe.commerce.merchant.application.port.out.MerchantPersistencePort;
import com.eypasoft.euframe.commerce.merchant.domain.Merchant;
import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 店铺名片：头像用店铺自己的，没设时用店主的个人头像。
 *
 * <p>钉住：自己设了就不去问店主；不安全的地址当作没设；两者都没有时留空给展示层；
 * 一批店铺至多问一次身份目录，且只问没设头像的那几家的店主；查不到的商户不在结果里。</p>
 */
class MerchantDirectoryTest {

    private static final String SHOP_AVATAR = "https://cdn.example.com/shop.png";
    private static final String OWNER_AVATAR = "https://cdn.example.com/owner.png";

    private final Map<Long, Merchant> stored = new java.util.HashMap<>();
    private IdentityAccountDirectory accounts;
    private MerchantDirectory directory;

    @BeforeEach
    void setUp() {
        MerchantPersistencePort merchants = mock(MerchantPersistencePort.class);
        when(merchants.findAllByIds(any())).thenAnswer(invocation -> {
            Collection<Long> ids = invocation.getArgument(0);
            return ids.stream().map(stored::get).filter(java.util.Objects::nonNull).toList();
        });
        accounts = mock(IdentityAccountDirectory.class);
        directory = new MerchantDirectory(merchants, accounts);
    }

    private void shop(long id, long owner, String logoUrl) {
        stored.put(id, new Merchant(id, owner, "店" + id, null, logoUrl, MerchantStatus.ACTIVE, "STANDARD"));
    }

    private static IdentityAccountView account(long id, String avatar) {
        return new IdentityAccountView(id, "u" + id, "店主" + id, avatar, null, "USER", 1, 1L, 1);
    }

    @Test
    void aShopThatSetItsOwnAvatarShowsItWithoutAskingForTheOwner() {
        shop(1, 21, SHOP_AVATAR);

        MerchantSummary summary = directory.summaryOf(1).orElseThrow();

        assertThat(summary).isEqualTo(new MerchantSummary(1, "店1", SHOP_AVATAR, true));
        verify(accounts, never()).findByIds(any());
    }

    @Test
    void aShopWithoutItsOwnAvatarShowsTheOwnersAvatar() {
        shop(1, 21, null);
        when(accounts.findByIds(Set.of(21L))).thenReturn(Map.of(21L, account(21, OWNER_AVATAR)));

        assertThat(directory.summaryOf(1).orElseThrow().avatarUrl()).isEqualTo(OWNER_AVATAR);
    }

    @Test
    void anUnsafeShopAvatarCountsAsUnsetAndTheOwnersAvatarStandsIn() {
        // 与用户头像同一口径：非 https 的外站地址不能出现在每个买家看的商品页上
        shop(1, 21, "http://tracker.example.com/pixel.png");
        when(accounts.findByIds(Set.of(21L))).thenReturn(Map.of(21L, account(21, OWNER_AVATAR)));

        assertThat(directory.summaryOf(1).orElseThrow().avatarUrl()).isEqualTo(OWNER_AVATAR);
    }

    @Test
    void theAvatarStaysEmptyWhenNeitherTheShopNorTheOwnerHasAUsableOne() {
        shop(1, 21, null);
        shop(2, 22, null);
        when(accounts.findByIds(any())).thenReturn(Map.of(21L, account(21, null), 22L, account(22, "javascript:alert(1)")));

        Map<Long, MerchantSummary> summaries = directory.summariesOf(List.of(1L, 2L));

        assertThat(summaries.get(1L).avatarUrl()).isNull();
        assertThat(summaries.get(2L).avatarUrl()).isNull();
    }

    @Test
    void aBatchAsksForTheOwnersOfShopsWithoutAvatarsOnceAndSkipsUnknownShops() {
        shop(1, 21, SHOP_AVATAR);
        shop(2, 22, null);
        shop(3, 23, null);
        when(accounts.findByIds(Set.of(22L, 23L))).thenReturn(Map.of(22L, account(22, OWNER_AVATAR)));

        Map<Long, MerchantSummary> summaries = directory.summariesOf(List.of(1L, 2L, 3L, 404L, 2L));

        verify(accounts).findByIds(Set.of(22L, 23L));
        assertThat(summaries).containsOnlyKeys(1L, 2L, 3L);
        assertThat(summaries.get(1L).avatarUrl()).isEqualTo(SHOP_AVATAR);
        assertThat(summaries.get(2L).avatarUrl()).isEqualTo(OWNER_AVATAR);
        // 店主账号已注销：名片照出，头像留空
        assertThat(summaries.get(3L).avatarUrl()).isNull();
    }

    @Test
    void anEmptyRequestTouchesNothing() {
        assertThat(directory.summariesOf(List.of())).isEmpty();
        verify(accounts, never()).findByIds(any());
    }
}
