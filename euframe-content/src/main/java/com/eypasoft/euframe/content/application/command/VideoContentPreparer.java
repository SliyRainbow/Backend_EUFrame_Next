package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.content.domain.model.MediaKind;
import com.eypasoft.euframe.content.domain.model.SubtitleFormat;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import static com.eypasoft.euframe.content.application.command.ContentInputRules.ensureUnique;
import static com.eypasoft.euframe.content.application.command.ContentInputRules.ensureUniqueIds;
import static com.eypasoft.euframe.content.application.command.ContentInputRules.optionalText;
import static com.eypasoft.euframe.content.application.command.ContentInputRules.requireLanguageTag;
import static com.eypasoft.euframe.content.application.command.ContentInputRules.requiredText;
import static com.eypasoft.euframe.content.application.command.ContentInputRules.validateAttachmentId;


/** 视频内容：分集与字幕的校验。分集时长取自已校验的视频资产，不信任客户端。 */
final class VideoContentPreparer {

    void collectAssetIds(CreateContentArticleCommand.VideoCommand video, Set<Long> ids) {
        video.episodes().forEach(episode -> {
            ReferencedAssets.collect(ids, episode.videoAssetId());
            ReferencedAssets.collect(ids, episode.posterAssetId());
            episode.subtitles().forEach(subtitle -> ReferencedAssets.collect(ids, subtitle.assetId()));
        });
    }

    ContentArticleWriteModel.VideoWriteModel prepare(
            CreateContentArticleCommand.VideoCommand video, ContentPreparation preparation
    ) {
        if (preparation.submission() && video.episodes().isEmpty()) {
            throw new BusinessException("提交视频文章至少需要一个视频分集");
        }
        ensureUnique(video.episodes().stream().map(CreateContentArticleCommand.VideoEpisodeCommand::position).toList(), "视频分集排序");
        ensureUniqueIds(video.episodes().stream().map(CreateContentArticleCommand.VideoEpisodeCommand::episodeId).toList(), "视频分集 ID");
        return new ContentArticleWriteModel.VideoWriteModel(
                video.episodes().stream().map(episode -> prepareEpisode(episode, preparation)).toList()
        );
    }

    private ContentArticleWriteModel.VideoEpisodeWriteModel prepareEpisode(
            CreateContentArticleCommand.VideoEpisodeCommand episode, ContentPreparation preparation
    ) {
        if (!preparation.allowExistingChildIds() && episode.episodeId() != null) {
            throw new BusinessException("创建文章时不能提交已有分集 ID");
        }
        if (episode.position() < 0 || episode.position() > 1_000_000) throw new BusinessException("视频分集排序超出允许范围");
        if (episode.episodeId() != null && episode.episodeId() <= 0) throw new BusinessException("视频分集 ID 无效");
        MediaAsset source = preparation.assets().require(episode.videoAssetId(), MediaKind.VIDEO, "视频文件");
        preparation.assets().optional(episode.posterAssetId(), MediaKind.IMAGE, "视频封面");
        ensureUnique(episode.subtitles().stream().map(CreateContentArticleCommand.VideoSubtitleCommand::position).toList(), "字幕排序");
        ensureUniqueIds(episode.subtitles().stream().map(CreateContentArticleCommand.VideoSubtitleCommand::subtitleId).toList(), "字幕 ID");
        ensureUnique(episode.subtitles().stream().filter(CreateContentArticleCommand.VideoSubtitleCommand::defaultSubtitle)
                .map(sub -> normalizeLanguageKey(sub.languageTag())).toList(), "同一语言的默认字幕");
        ensureUnique(episode.subtitles().stream()
                .map(sub -> normalizeLanguageKey(sub.languageTag()) + ":" + sub.assetId()).toList(),
                "同一分集下相同语言的字幕文件");
        boolean existingEpisode = preparation.allowExistingChildIds() && episode.episodeId() != null;
        List<ContentArticleWriteModel.VideoSubtitleWriteModel> subtitles = episode.subtitles().stream()
                .map(subtitle -> prepareSubtitle(subtitle, existingEpisode, preparation.assets()))
                .toList();
        return new ContentArticleWriteModel.VideoEpisodeWriteModel(
                episode.episodeId(), requiredText(episode.title(), "分集标题", 200), episode.position(), episode.videoAssetId(),
                episode.posterAssetId(), source.durationMs(), subtitles
        );
    }

    private ContentArticleWriteModel.VideoSubtitleWriteModel prepareSubtitle(
            CreateContentArticleCommand.VideoSubtitleCommand subtitle, boolean existingEpisode, ReferencedAssets assets
    ) {
        validateAttachmentId(subtitle.subtitleId(), existingEpisode, "字幕");
        if (subtitle.position() < 0 || subtitle.position() > Short.MAX_VALUE) throw new BusinessException("字幕排序超出允许范围");
        requireLanguageTag(subtitle.languageTag());
        SubtitleFormat format = Objects.requireNonNull(subtitle.format(), "subtitle format");
        assets.require(subtitle.assetId(), MediaKind.SUBTITLE, "字幕文件");
        return new ContentArticleWriteModel.VideoSubtitleWriteModel(
                subtitle.subtitleId(), subtitle.assetId(), subtitle.languageTag(), optionalText(subtitle.label(), 100),
                format,
                subtitle.defaultSubtitle(), subtitle.position()
        );
    }

    private static String normalizeLanguageKey(String languageTag) {
        return languageTag == null ? "" : languageTag.trim().toLowerCase(Locale.ROOT);
    }
}
