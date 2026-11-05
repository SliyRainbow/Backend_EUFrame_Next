package com.eypasoft.euframe.content.application.query;

import java.util.List;

/** A consistent snapshot of the published work; revisions never enter this model. */
public record LiteratureExportBook(long id, long authorId, String title, String summary, List<Chapter> chapters) {
    public LiteratureExportBook { chapters = List.copyOf(chapters); }
    public record Chapter(long id, String title, String bodyHtml) { }
}
