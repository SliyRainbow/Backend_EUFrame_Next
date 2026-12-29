package com.eypasoft.euframe.content.adapter.in.web;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.time.Instant;

/**
 * 保存文学作品阅读进度的请求体。scrollRatio 允许超出 [0, 1] 并在应用层钳位；updatedAt 可选，用于离线/游客合并时的 last-write-wins。
 */
public record UpsertLiteratureReadingProgressRequest(
        @NotNull @Positive Long chapterId,
        Double scrollRatio,
        Instant updatedAt
) { }
