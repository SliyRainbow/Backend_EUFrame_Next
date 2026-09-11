package com.eypasoft.euframe.content.domain.model;

public sealed interface ArticleContent permits VideoContent, MusicContent, LiteratureContent, GalleryContent, GameContent {
    ArticleType type();
}
