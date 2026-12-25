package com.eypasoft.euframe.content.domain.model;

import com.eypasoft.euframe.content.api.model.ArticleType;

public sealed interface ArticleContent permits VideoContent, MusicContent, LiteratureContent, GalleryContent, GameContent {
    ArticleType type();
}
