package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.domain.model.GalleryLayout;
import com.eypasoft.euframe.content.domain.model.MediaKind;

import java.util.Set;
import static com.eypasoft.euframe.content.application.command.ContentInputRules.ensureUnique;
import static com.eypasoft.euframe.content.application.command.ContentInputRules.ensureUniqueIds;
import static com.eypasoft.euframe.content.application.command.ContentInputRules.optionalText;


/**
 * 图集内容：有序的图片及每张的标题、说明、替代文字。
 *
 * <p>图集有专门的图片展示区，作品说明里不允许再插图——否则同一组图会分散在两处，
 * 灯箱、下载和封面回退都只认展示区里的图片。</p>
 */
final class GalleryContentPreparer {

    /** 老站单个图集最多 101 张；上限留出余量，同时约束一次保存的请求体与审核工作量。 */
    static final int MAX_IMAGES = 200;

    void collectAssetIds(CreateContentArticleCommand.GalleryCommand gallery, Set<Long> ids) {
        gallery.images().forEach(image -> ReferencedAssets.collect(ids, image.imageAssetId()));
    }

    ContentArticleWriteModel.GalleryWriteModel prepare(
            CreateContentArticleCommand.GalleryCommand gallery, ContentPreparation preparation
    ) {
        if (preparation.bodyImages().count() > 0) {
            throw new BusinessException("图集的图片请放在图集区，作品说明里不能插入图片");
        }
        if (preparation.submission() && gallery.images().isEmpty()) throw new BusinessException("提交图集至少需要一张图片");
        if (gallery.images().size() > MAX_IMAGES) throw new BusinessException("一个图集最多 " + MAX_IMAGES + " 张图片");
        ensureUnique(gallery.images().stream().map(CreateContentArticleCommand.GalleryImageCommand::position).toList(), "图片排序");
        ensureUniqueIds(gallery.images().stream().map(CreateContentArticleCommand.GalleryImageCommand::imageId).toList(), "图集图片 ID");
        ensureUnique(gallery.images().stream().map(CreateContentArticleCommand.GalleryImageCommand::imageAssetId).toList(), "图集里的同一张图片");
        return new ContentArticleWriteModel.GalleryWriteModel(
                gallery.layout() == null ? GalleryLayout.MASONRY : gallery.layout(),
                gallery.images().stream().map(image -> prepareImage(image, preparation)).toList()
        );
    }

    private ContentArticleWriteModel.GalleryImageWriteModel prepareImage(
            CreateContentArticleCommand.GalleryImageCommand image, ContentPreparation preparation
    ) {
        if (!preparation.allowExistingChildIds() && image.imageId() != null) {
            throw new BusinessException("创建图集时不能提交已有图片 ID");
        }
        if (image.imageId() != null && image.imageId() <= 0) throw new BusinessException("图集图片 ID 无效");
        if (image.position() < 0 || image.position() > 1_000_000) throw new BusinessException("图片排序超出允许范围");
        preparation.assets().require(image.imageAssetId(), MediaKind.IMAGE, "图集图片");
        return new ContentArticleWriteModel.GalleryImageWriteModel(
                image.imageId(), image.imageAssetId(), image.position(),
                optionalText(image.title(), 200), optionalText(image.caption(), 1000), optionalText(image.altText(), 300)
        );
    }
}
