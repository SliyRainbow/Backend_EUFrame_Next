package com.eypasoft.euframe.user.decoration.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.user.api.DecorationCatalogAdministration;
import com.eypasoft.euframe.user.api.DecorationKind;
import com.eypasoft.euframe.user.decoration.application.port.out.DecorationCatalogPersistencePort;
import com.eypasoft.euframe.user.decoration.domain.CatalogItem;
import com.eypasoft.euframe.user.decoration.domain.DecorationLook;
import com.eypasoft.euframe.user.ledger.domain.WalletPrice;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/** 装扮目录的后台管理：上架什么、长什么样、卖多少、能用多久。 */
@Service
public class DecorationCatalogService implements DecorationCatalogAdministration {

    private final DecorationCatalogPersistencePort catalog;

    public DecorationCatalogService(DecorationCatalogPersistencePort catalog) {
        this.catalog = catalog;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<CatalogItemView> list(DecorationKind kind, PageWindow page) {
        PageResult<CatalogItem> items = catalog.findAll(kind, page);
        Map<Long, Long> owners = catalog.countOwners(items.content().stream().map(CatalogItem::id).toList());
        return items.map(item -> toView(item, owners.getOrDefault(item.id(), 0L)));
    }

    @Override
    @Transactional
    public CatalogItemView create(DecorationKind kind, CatalogItemDraft draft) {
        return toView(catalog.save(build(CatalogItem.UNSAVED_ID, kind, draft)), 0L);
    }

    /** 种类沿用原来的：表单里改不了，接口上也不认。 */
    @Override
    @Transactional
    public CatalogItemView update(long itemId, CatalogItemDraft draft) {
        CatalogItem existing = catalog.findById(itemId).orElseThrow(DecorationCatalogService::notFound);
        CatalogItem saved = catalog.save(build(itemId, existing.kind(), draft));
        return toView(saved, catalog.countOwners(List.of(itemId)).getOrDefault(itemId, 0L));
    }

    /**
     * 只删没上架、也从没卖出过的。先下架再删，买的人就不会撞上一件正在消失的装扮；
     * 卖出过的有拥有与购买记录引用着，只能一直下架（库里的外键也会拒绝）。
     */
    @Override
    @Transactional
    public void delete(long itemId) {
        CatalogItem item = catalog.findById(itemId).orElseThrow(DecorationCatalogService::notFound);
        if (item.listed()) {
            throw new BusinessException(409, "decoration.item_listed", "请先下架再删除");
        }
        if (catalog.isReferenced(itemId)) {
            throw new BusinessException(409, "decoration.item_in_use", "已经有人买过这件装扮，只能下架");
        }
        catalog.delete(itemId);
    }

    private static CatalogItem build(long id, DecorationKind kind, CatalogItemDraft draft) {
        if (draft == null) throw new BusinessException(400, "decoration.draft_required", "请填写装扮信息");
        if (draft.priceAmount() != null) {
            throw new BusinessException(400, "wallet.payment_method_unavailable", "装扮商城仅支持积分定价，不支持余额定价");
        }
        return new CatalogItem(id, kind, draft.name(), draft.description(),
                DecorationLook.of(kind, draft.imageUrl(), draft.titleText(), draft.color()),
                new WalletPrice(draft.pricePoints(), null),
                draft.durationDays(), draft.listed(), draft.sortOrder());
    }

    private static CatalogItemView toView(CatalogItem item, long ownerCount) {
        DecorationLook.Fields look = item.look().fields();
        return new CatalogItemView(item.id(), item.kind(), item.name(), item.description(),
                look.imageUrl(), look.titleText(), look.color(),
                item.price().points(), null, item.durationDays(),
                item.listed(), item.sortOrder(), ownerCount);
    }

    private static BusinessException notFound() {
        return new BusinessException(404, "decoration.item_not_found", "装扮不存在");
    }
}
