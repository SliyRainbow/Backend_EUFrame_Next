package com.eypasoft.euframe.commerce.merchant.application;

import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.commerce.merchant.application.port.out.MerchantPersistencePort;
import com.eypasoft.euframe.commerce.merchant.domain.Merchant;
import com.eypasoft.euframe.commerce.merchant.domain.MerchantEvent;
import com.eypasoft.euframe.commerce.merchant.domain.MerchantTier;
import com.eypasoft.euframe.commerce.merchant.domain.NewMerchant;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static org.mockito.Mockito.mock;

/**
 * 商户端口的最小替身：认得构造时的那家店（跨店用例再用 {@link #withShop} 多开几家）与各自的店主，
 * 回答商品、订单与评价鉴权要问的「这个人开的是哪家店」「这家店还在不在营业」，
 * 也记下平台处置（状态、分级与处置记录）。分级有两档：STANDARD（5%）与 PREMIUM（3%）。
 *
 * <p>入驻相关的方法在这些用例里用不到，调用即视为编排出错，直接失败而不是静默返回默认值。</p>
 */
public final class MerchantStorageStub implements MerchantPersistencePort {

    public static final String DISPLAY_NAME = "周边小铺";

    private final long merchantId;
    private final Map<Long, Merchant> shops = new LinkedHashMap<>();
    private final List<MerchantEvent> events = new ArrayList<>();
    private final List<MerchantTier> tiers = List.of(
            new MerchantTier("STANDARD", "标准商户", new BigDecimal("0.0500"), null),
            new MerchantTier("PREMIUM", "优选商户", new BigDecimal("0.0300"), null));

    public MerchantStorageStub(long merchantId, long ownerUserId) {
        this(merchantId, ownerUserId, MerchantStatus.ACTIVE);
    }

    /** 测「停用的店不能发货、不能卖货」这类用例时指定店铺状态。 */
    public MerchantStorageStub(long merchantId, long ownerUserId, MerchantStatus status) {
        this.merchantId = merchantId;
        withShop(merchantId, ownerUserId, status);
    }

    /** 再开一家店：跨店结算这类用例要不止一家。 */
    public MerchantStorageStub withShop(long merchantId, long ownerUserId, MerchantStatus status) {
        shops.put(merchantId, new Merchant(merchantId, ownerUserId, DISPLAY_NAME, null, null, status, "STANDARD"));
        return this;
    }

    public MerchantStorageStub withShop(long merchantId, long ownerUserId) {
        return withShop(merchantId, ownerUserId, MerchantStatus.ACTIVE);
    }

    @Override
    public long create(NewMerchant merchant) {
        throw new UnsupportedOperationException("经营类用例不应开商户");
    }

    @Override
    public boolean existsByOwner(long ownerUserId) {
        return findByOwner(ownerUserId).isPresent();
    }

    @Override
    public Optional<Merchant> findByOwner(long ownerUserId) {
        return shops.values().stream().filter(shop -> shop.ownerUserId() == ownerUserId).findFirst();
    }

    @Override
    public List<Merchant> findAllByIds(Collection<Long> merchantIds) {
        // 查不到的 id 不出现在结果里，正是端口约定的行为
        return merchantIds.stream().distinct().map(shops::get).filter(Objects::nonNull).toList();
    }

    @Override
    public Merchant save(Merchant merchant) {
        if (!shops.containsKey(merchant.id())) {
            throw new IllegalStateException("替身不认得店铺 " + merchant.id());
        }
        shops.put(merchant.id(), merchant);
        return merchant;
    }

    @Override
    public Optional<Merchant> findByIdForUpdate(long merchantId) {
        return Optional.ofNullable(shops.get(merchantId));
    }

    @Override
    public PageResult<Merchant> findAll(MerchantStatus status, PageWindow window) {
        List<Merchant> matching = shops.values().stream()
                .filter(shop -> status == null || shop.status() == status)
                .sorted(Comparator.comparingLong(Merchant::id).reversed())
                .toList();
        List<Merchant> page = matching.stream().skip((long) window.number() * window.size())
                .limit(window.size()).toList();
        return PageResult.of(page, window, matching.size());
    }

    @Override
    public Merchant recordAdministration(Merchant merchant, MerchantEvent event) {
        if (!shops.containsKey(merchant.id())) {
            throw new IllegalStateException("替身不认得店铺 " + merchant.id());
        }
        shops.put(merchant.id(), merchant);
        events.add(new MerchantEvent((long) events.size() + 1, event.merchantId(), event.action(),
                event.fromValue(), event.toValue(), event.actorUserId(), event.reason(), Instant.EPOCH));
        return merchant;
    }

    @Override
    public List<MerchantEvent> findEvents(long merchantId) {
        return events.stream().filter(event -> event.merchantId() == merchantId).toList();
    }

    @Override
    public List<MerchantTier> findTiers() {
        return tiers;
    }

    /** 构造时的那家店（改过资料之后是改过的那一份）。 */
    public Merchant merchant() {
        return shops.get(merchantId);
    }

    /**
     * 用这个替身开一份店铺名片目录。身份目录是空的：店铺没设头像时名片里的头像为 null
     * （店主头像兜底由 {@code MerchantDirectoryTest} 专门钉住）。
     */
    public MerchantDirectory directory() {
        return new MerchantDirectory(this, mock(IdentityAccountDirectory.class));
    }

    /** 商户后台的身份入口，接在这个替身上。 */
    public MerchantWorkspaceService workspace() {
        return new MerchantWorkspaceService(this, directory());
    }

    /** 加购与结算用的「能不能卖」规则，接在这个替身上。 */
    public MerchantSalePolicy salePolicy() {
        return new MerchantSalePolicy(this);
    }
}
