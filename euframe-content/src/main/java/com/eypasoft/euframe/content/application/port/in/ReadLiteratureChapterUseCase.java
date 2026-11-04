package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.application.query.LiteratureChapterView;
import com.eypasoft.euframe.content.domain.model.ContentRating;

import java.util.Optional;

/**
 * 按章读小说正文。
 *
 * <p>读者：作品对别人可读（与作品详情同一套可见性），且不超过读者的分级上限；作者本人不受分级限制，与作品详情一致。
 * 作者编辑：作品编辑器只随作品带目录，正文在作者打开某一章时才按章加载。</p>
 */
public interface ReadLiteratureChapterUseCase {

    /**
     * @param viewerId     读者账号，游客为 null
     * @param viewerRating 读者的分级上限，缺失按最严处理
     */
    ChapterReading read(long articleId, long chapterId, Long viewerId, ContentRating viewerRating);

    /** 作者自己作品里的一章（作品当前的这一版，不论发布与否）；不是作者本人或章节不存在时为空 */
    Optional<LiteratureChapterView.ChapterBody> editable(long articleId, long chapterId, long actorId);

    sealed interface ChapterReading permits Readable, RatingRestricted, NotFound { }

    record Readable(LiteratureChapterView.ReadableChapter chapter) implements ChapterReading { }

    /** 章节存在且可读，但分级超过读者上限：只承认这一点，不透露任何内容 */
    record RatingRestricted() implements ChapterReading { }

    record NotFound() implements ChapterReading { }
}
