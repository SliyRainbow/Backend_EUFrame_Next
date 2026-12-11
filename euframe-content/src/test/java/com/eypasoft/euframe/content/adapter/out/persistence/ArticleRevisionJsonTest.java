package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.command.CreateContentArticleCommand;
import com.eypasoft.euframe.content.domain.model.ArticleVisibility;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.DownloadPolicy;
import com.eypasoft.euframe.content.domain.model.GalleryLayout;
import com.eypasoft.euframe.content.domain.model.GameArchitecture;
import com.eypasoft.euframe.content.domain.model.GamePlatform;
import com.eypasoft.euframe.content.domain.model.LyricsFormat;
import com.eypasoft.euframe.content.domain.model.SubtitleFormat;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 修订稿以写入命令的 JSON 存库：五类作品都要原样读回，品类登记不能漏，命令以后加字段不影响读旧数据。
 */
class ArticleRevisionJsonTest {

    private final ObjectMapper json = JdbcArticleRevisionAdapter.revisionJson(
            JsonMapper.builder().findAndAddModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build());

    @Test
    void everyContentTypeIsRegisteredForTheRevisionJson() {
        Set<Class<?>> registered = Arrays.stream(
                        JdbcArticleRevisionAdapter.TypedContentJson.class.getAnnotation(JsonSubTypes.class).value())
                .map(JsonSubTypes.Type::value).collect(Collectors.toSet());

        assertEquals(Set.of(CreateContentArticleCommand.TypedContentCommand.class.getPermittedSubclasses()), registered);
    }

    @Test
    void everyContentTypeRoundTripsUnchanged() throws Exception {
        List<CreateContentArticleCommand.TypedContentCommand> contents = List.of(
                new CreateContentArticleCommand.VideoCommand(List.of(new CreateContentArticleCommand.VideoEpisodeCommand(
                        11L, "第一集", 0, 101, 102L, List.of(new CreateContentArticleCommand.VideoSubtitleCommand(
                                21L, 103, "zh-CN", "中文", SubtitleFormat.VTT, true, 0))),
                        new CreateContentArticleCommand.VideoEpisodeCommand(null, "新的一集", 1, 104, null, List.of()))),
                new CreateContentArticleCommand.MusicCommand("专辑", "歌手", LocalDate.parse("2026-09-01"), List.of(
                        new CreateContentArticleCommand.MusicTrackCommand(31L, "曲目", null, 1, 1, 0, 201, null, List.of(
                                new CreateContentArticleCommand.MusicLyricsCommand(null, "zh-CN", LyricsFormat.LRC,
                                        "[00:01]歌词", null, 0, true))))),
                new CreateContentArticleCommand.GalleryCommand(GalleryLayout.GRID, List.of(
                        new CreateContentArticleCommand.GalleryImageCommand(41L, 301, 0, "标题", null, "替代文本"))),
                new CreateContentArticleCommand.GameCommand("工作室", null, null, List.of(
                        new CreateContentArticleCommand.GameReleaseCommand(51L, "1.0", LocalDate.parse("2026-08-01"), "说明", 0,
                                List.of(new CreateContentArticleCommand.GamePackageCommand(
                                        61L, 401, "本体", GamePlatform.WINDOWS, GameArchitecture.X64, 0)),
                                List.of(new CreateContentArticleCommand.GameDownloadLinkCommand(
                                        null, "网盘", "https://pan.baidu.com/s/1abc", "qwer", GamePlatform.OTHER, 0)))),
                        List.of(new CreateContentArticleCommand.GameMediaCommand(402, 0, "实机演示"))),
                new CreateContentArticleCommand.LiteratureCommand(List.of(
                        new CreateContentArticleCommand.LiteratureChapterCommand(71L, "沿用正文", null),
                        new CreateContentArticleCommand.LiteratureChapterCommand(null, "新章", "<p>正文</p>")))
        );
        for (CreateContentArticleCommand.TypedContentCommand content : contents) {
            CreateContentArticleCommand command = new CreateContentArticleCommand(
                    content.type(), null, ArticleVisibility.UNLISTED, "标题", "简介", "<p>正文</p>", 9L,
                    ContentRating.TEEN, List.of("标签"), List.of(3L), content
            );
            assertEquals(command, json.readValue(json.writeValueAsString(command), CreateContentArticleCommand.class),
                    content.type().name());
        }
    }

    @Test
    void oldVideoRevisionDropsOnlyTheUnusedPreviewFlagWhenSavedAgain() throws Exception {
        CreateContentArticleCommand read = json.readValue("""
                {"type":"VIDEO","title":"Saved revision","tags":[],"taxonomyTermIds":[],
                 "content":{"kind":"VIDEO","episodes":[{"episodeId":11,"title":"Episode","position":0,
                   "videoAssetId":101,"posterAssetId":102,"preview":true,"subtitles":[
                     {"subtitleId":21,"assetId":103,"languageTag":"zh-CN","label":"Subtitles",
                      "format":"VTT","defaultSubtitle":true,"position":0}]}]},
                 "downloads":{"resources":[{"assetId":101,"policy":"PASS"}],"ebookPolicy":"ALLOW"}}
                """, CreateContentArticleCommand.class);
        var video = (CreateContentArticleCommand.VideoCommand) read.content();
        assertEquals(11L, video.episodes().getFirst().episodeId());
        assertEquals(103L, video.episodes().getFirst().subtitles().getFirst().assetId());
        assertEquals(DownloadPolicy.PASS, read.downloads().resources().getFirst().policy());
        String saved = json.writeValueAsString(read);
        assertTrue(!json.readTree(saved).at("/content/episodes/0").has("preview"));
        assertEquals(read, json.readValue(saved, CreateContentArticleCommand.class));
    }

    @Test
    void fieldsTheCommandNoLongerKnowsAreIgnored() throws Exception {
        CreateContentArticleCommand read = json.readValue("""
                {"type":"LITERATURE","title":"旧修订稿","retired":"字段","tags":[],"taxonomyTermIds":[],
                 "content":{"kind":"LITERATURE","chapters":[{"chapterId":1,"title":"第一章","bodyHtml":null,"retired":1}]}}
                """, CreateContentArticleCommand.class);

        assertEquals("旧修订稿", read.title());
        assertTrue(read.content() instanceof CreateContentArticleCommand.LiteratureCommand literature
                && literature.chapters().getFirst().chapterId() == 1L);
    }

    @Test
    void legacyGameRevisionWithoutMediaFieldDeserializesAsUnspecified() throws Exception {
        CreateContentArticleCommand read = json.readValue("""
                {"type":"GAME","title":"旧游戏修订稿","tags":[],"taxonomyTermIds":[],
                 "content":{"kind":"GAME","developer":"Studio","engine":"Unity","releases":[]}}
                """, CreateContentArticleCommand.class);
        var game = (CreateContentArticleCommand.GameCommand) read.content();
        assertNull(game.media());
    }
}
