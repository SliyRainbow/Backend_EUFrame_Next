package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.domain.model.LyricsFormat;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.content.domain.model.MediaKind;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import static com.eypasoft.euframe.content.application.command.ContentInputRules.ensureUnique;
import static com.eypasoft.euframe.content.application.command.ContentInputRules.ensureUniqueIds;
import static com.eypasoft.euframe.content.application.command.ContentInputRules.optionalText;
import static com.eypasoft.euframe.content.application.command.ContentInputRules.requireLanguageTag;
import static com.eypasoft.euframe.content.application.command.ContentInputRules.requiredText;
import static com.eypasoft.euframe.content.application.command.ContentInputRules.validateAttachmentId;


/** 音乐内容：专辑文字、曲目与歌词的校验。曲目时长取自已校验的音频资产，不信任客户端。 */
final class MusicContentPreparer {

    void collectAssetIds(CreateContentArticleCommand.MusicCommand music, Set<Long> ids) {
        music.tracks().forEach(track -> {
            ReferencedAssets.collect(ids, track.audioAssetId());
            ReferencedAssets.collect(ids, track.coverAssetId());
            track.lyrics().forEach(lyrics -> ReferencedAssets.collect(ids, lyrics.sourceAssetId()));
        });
    }

    ContentArticleWriteModel.MusicWriteModel prepare(
            CreateContentArticleCommand.MusicCommand music, ContentPreparation preparation
    ) {
        if (preparation.submission() && music.tracks().isEmpty()) throw new BusinessException("提交音乐文章至少需要一个曲目");
        ensureUnique(music.tracks().stream().map(CreateContentArticleCommand.MusicTrackCommand::position).toList(), "曲目排序");
        ensureUniqueIds(music.tracks().stream().map(CreateContentArticleCommand.MusicTrackCommand::trackId).toList(), "曲目 ID");
        Set<String> discTracks = new HashSet<>();
        List<ContentArticleWriteModel.MusicTrackWriteModel> tracks = music.tracks().stream()
                .map(track -> prepareTrack(track, discTracks, preparation))
                .toList();
        return new ContentArticleWriteModel.MusicWriteModel(
                optionalText(music.albumTitle(), 200), optionalText(music.albumArtist(), 200), music.releaseDate(), tracks
        );
    }

    private ContentArticleWriteModel.MusicTrackWriteModel prepareTrack(
            CreateContentArticleCommand.MusicTrackCommand track, Set<String> discTracks, ContentPreparation preparation
    ) {
        if (!preparation.allowExistingChildIds() && track.trackId() != null) {
            throw new BusinessException("创建文章时不能提交已有曲目 ID");
        }
        if (track.position() < 0 || track.position() > 1_000_000
                || track.discNumber() <= 0 || track.discNumber() > 1000
                || track.trackNumber() <= 0 || track.trackNumber() > 1000) {
            throw new BusinessException("碟号、曲号或曲目排序超出允许范围");
        }
        if (track.trackId() != null && track.trackId() <= 0) throw new BusinessException("音乐曲目 ID 无效");
        if (!discTracks.add(track.discNumber() + ":" + track.trackNumber())) {
            throw new BusinessException("同一文章内碟号和曲号不能重复");
        }
        MediaAsset source = preparation.assets().require(track.audioAssetId(), MediaKind.AUDIO, "音频文件");
        preparation.assets().optional(track.coverAssetId(), MediaKind.IMAGE, "曲目封面");
        ensureUniqueIds(track.lyrics().stream().map(CreateContentArticleCommand.MusicLyricsCommand::lyricsId).toList(), "歌词 ID");
        ensureUnique(track.lyrics().stream().filter(CreateContentArticleCommand.MusicLyricsCommand::defaultLyrics)
                .map(CreateContentArticleCommand.MusicLyricsCommand::languageTag).toList(), "同一语言的默认歌词");
        boolean existingTrack = preparation.allowExistingChildIds() && track.trackId() != null;
        List<ContentArticleWriteModel.MusicLyricsWriteModel> lyrics = track.lyrics().stream()
                .map(item -> prepareLyrics(item, existingTrack, preparation.assets()))
                .toList();
        return new ContentArticleWriteModel.MusicTrackWriteModel(
                track.trackId(), requiredText(track.title(), "曲目标题", 200), optionalText(track.artist(), 200),
                track.discNumber(), track.trackNumber(), track.position(), track.audioAssetId(),
                track.coverAssetId(), source.durationMs(), lyrics
        );
    }

    private ContentArticleWriteModel.MusicLyricsWriteModel prepareLyrics(
            CreateContentArticleCommand.MusicLyricsCommand item, boolean existingTrack, ReferencedAssets assets
    ) {
        validateAttachmentId(item.lyricsId(), existingTrack, "歌词");
        requireLanguageTag(item.languageTag());
        LyricsFormat format = Objects.requireNonNull(item.format(), "lyrics format");
        if ((item.contentText() == null || item.contentText().isBlank()) && item.sourceAssetId() == null) {
            throw new BusinessException("歌词必须包含正文或歌词文件");
        }
        assets.optional(item.sourceAssetId(), MediaKind.LYRICS, "歌词文件");
        return new ContentArticleWriteModel.MusicLyricsWriteModel(
                item.lyricsId(), item.languageTag(), format,
                optionalText(item.contentText(), 200_000), item.sourceAssetId(), item.offsetMs(), item.defaultLyrics()
        );
    }
}
