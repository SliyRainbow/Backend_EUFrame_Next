package com.eypasoft.euframe.user.decoration.application.port.out;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.user.api.DecorationKind;
import com.eypasoft.euframe.user.decoration.domain.CatalogItem;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/** 装扮目录的存储端口。排序一律是种类、排序值、id。 */
public interface DecorationCatalogPersistencePort {

    Optional<CatalogItem> findById(long itemId);

    /** 在卖的装扮。@param kind 空为全部种类 */
    PageResult<CatalogItem> findListed(DecorationKind kind, PageWindow page);

    /** 全部装扮（含未上架），后台用。@param kind 空为全部种类 */
    PageResult<CatalogItem> findAll(DecorationKind kind, PageWindow page);

    /** id 为 {@link CatalogItem#UNSAVED_ID} 时新建，否则覆盖（种类不改）。 */
    CatalogItem save(CatalogItem item);

    /** 每件装扮有几个人拥有（含已到期的）；没人拥有的不在结果里。 */
    Map<Long, Long> countOwners(Collection<Long> itemIds);

    /** 有没有人拥有或买过：有就只能下架、不能删。 */
    boolean isReferenced(long itemId);

    void delete(long itemId);
}
