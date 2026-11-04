package com.eypasoft.euframe.content.application.query;

/** 召回的一条候选：作品 id 和它在这一路里的分数（只在同一路内部可比）。 */
public record ScoredContent(long articleId, double score) { }
