package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.command.CreateContentArticleCommand;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.GalleryLayout;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CreateContentArticleRequestTest {

    @Test
    void mapsAGalleryPayloadIntoAGalleryCommand() {
        CreateContentArticleRequest request = request(ArticleType.GALLERY);
        CreateContentArticleRequest.GalleryImagePayload image = new CreateContentArticleRequest.GalleryImagePayload();
        image.setImageAssetId(31);
        image.setCaption("第一页");
        CreateContentArticleRequest.GalleryPayload gallery = new CreateContentArticleRequest.GalleryPayload();
        gallery.setLayout(GalleryLayout.GRID);
        gallery.setImages(List.of(image));
        request.setGallery(gallery);

        var content = assertInstanceOf(CreateContentArticleCommand.GalleryCommand.class, request.toCommand().content());

        assertEquals(GalleryLayout.GRID, content.layout());
        assertEquals(31L, content.images().getFirst().imageAssetId());
        assertEquals("第一页", content.images().getFirst().caption());
    }

    @Test
    void rejectsContentOfAnotherTypeAlongsideTheMatchingOne() {
        CreateContentArticleRequest request = request(ArticleType.GALLERY);
        request.setGallery(new CreateContentArticleRequest.GalleryPayload());
        request.setVideo(new CreateContentArticleRequest.VideoPayload());

        assertThrows(BusinessException.class, request::toCommand);
    }

    @Test
    void rejectsAMissingPayloadForTheDeclaredType() {
        assertThrows(BusinessException.class, request(ArticleType.GALLERY)::toCommand);
    }

    /** 章节随作品一起提交；没回传正文的已有章节正文为 null（沿用现在的正文） */
    @Test
    void aNovelCarriesItsChaptersInOrder() {
        CreateContentArticleRequest request = request(ArticleType.LITERATURE);
        assertThrows(BusinessException.class, request::toCommand);

        CreateContentArticleRequest.LiteraturePayload literature = new CreateContentArticleRequest.LiteraturePayload();
        assertEquals(List.of(), ((CreateContentArticleCommand.LiteratureCommand) literature.toCommand()).chapters());
        CreateContentArticleRequest.LiteratureChapterPayload kept = new CreateContentArticleRequest.LiteratureChapterPayload();
        kept.setChapterId(5L);
        kept.setTitle("第一章");
        CreateContentArticleRequest.LiteratureChapterPayload added = new CreateContentArticleRequest.LiteratureChapterPayload();
        added.setTitle("第二章");
        added.setBodyHtml("<p>新章</p>");
        literature.setChapters(List.of(kept, added));
        request.setLiterature(literature);
        assertEquals(new CreateContentArticleCommand.LiteratureCommand(List.of(
                new CreateContentArticleCommand.LiteratureChapterCommand(5L, "第一章", null),
                new CreateContentArticleCommand.LiteratureChapterCommand(null, "第二章", "<p>新章</p>")
        )), request.toCommand().content());

        request.setGallery(new CreateContentArticleRequest.GalleryPayload());
        assertThrows(BusinessException.class, request::toCommand);
    }

    private CreateContentArticleRequest request(ArticleType type) {
        CreateContentArticleRequest request = new CreateContentArticleRequest();
        request.setType(type);
        request.setTitle("标题");
        return request;
    }
}
