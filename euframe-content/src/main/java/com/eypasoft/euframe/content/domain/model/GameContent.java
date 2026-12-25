package com.eypasoft.euframe.content.domain.model;

import com.eypasoft.euframe.content.api.model.GamePlatform;

import com.eypasoft.euframe.content.api.model.GameArchitecture;

import com.eypasoft.euframe.content.api.model.DownloadPolicy;

import com.eypasoft.euframe.content.api.model.ArticleType;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * 游戏作品：开发者、引擎、首发日期，以及按版本组织的下载资源。
 *
 * <p>一个版本下有两类资源：站内上传的资源文件（{@link GamePackage}）与网盘链接（{@link GameDownloadLink}）。
 * 网盘地址与提取码属于受控信息，公开详情只给名称、平台与域名，完整地址由单独的接口按登录与限流发放。</p>
 */
public record GameContent(String developer, String engine, LocalDate releaseDate, List<GameRelease> releases,
                          List<GameMedia> media) implements ArticleContent {
    public GameContent(String developer, String engine, LocalDate releaseDate, List<GameRelease> releases) {
        this(developer, engine, releaseDate, releases, List.of());
    }

    public GameContent {
        releases = List.copyOf(Objects.requireNonNull(releases, "releases"));
        media = media == null ? List.of() : List.copyOf(media);
        requireDistinctPositions(releases.stream().map(GameRelease::position).toList(), "game release");
        requireDistinctPositions(media.stream().map(GameMedia::position).toList(), "game media");
    }

    /** 宣传素材沿用作品的 PROMOTION 关联；与下载资源独立，不复制媒体文件。 */
    public record GameMedia(long assetId, int position, String label) {
        public GameMedia {
            if (assetId <= 0 || position < 0) throw new IllegalArgumentException("invalid game media reference");
            label = label == null ? "" : label;
        }
    }

    @Override
    public ArticleType type() {
        return ArticleType.GAME;
    }

    /** @param versionName 为空表示未标注版本（老数据） */
    public record GameRelease(
            long id, String versionName, LocalDate releaseDate, String notes, int position,
            List<GamePackage> packages, List<GameDownloadLink> links
    ) {
        public GameRelease {
            if (id <= 0) throw new IllegalArgumentException("game release ID must be positive");
            if (position < 0) throw new IllegalArgumentException("game release position must not be negative");
            packages = List.copyOf(Objects.requireNonNull(packages, "packages"));
            links = List.copyOf(Objects.requireNonNull(links, "links"));
            requireDistinctPositions(packages.stream().map(GamePackage::position).toList(), "game package");
            requireDistinctPositions(links.stream().map(GameDownloadLink::position).toList(), "game download link");
        }
    }

    /** @param label 资源说明，如「本体」「中文语言包」；可为空 */
    public record GamePackage(
            long id, long assetId, String label, GamePlatform platform, GameArchitecture architecture, int position
    ) {
        public GamePackage {
            if (id <= 0 || assetId <= 0) throw new IllegalArgumentException("game package and asset IDs must be positive");
            Objects.requireNonNull(platform, "platform");
            Objects.requireNonNull(architecture, "architecture");
            if (position < 0) throw new IllegalArgumentException("game package position must not be negative");
        }
    }

    public record GameDownloadLink(
            long id, String label, String url, String extractionCode, GamePlatform platform, int position,
            DownloadPolicy downloadPolicy
    ) {
        public GameDownloadLink(long id, String label, String url, String extractionCode, GamePlatform platform, int position) {
            this(id, label, url, extractionCode, platform, position, DownloadPolicy.ALLOW);
        }

        public GameDownloadLink {
            if (id <= 0) throw new IllegalArgumentException("game download link ID must be positive");
            if (label == null || label.isBlank()) throw new IllegalArgumentException("game download link label must not be blank");
            if (url == null || !url.startsWith("https://")) throw new IllegalArgumentException("game download link must use https");
            Objects.requireNonNull(platform, "platform");
            if (position < 0) throw new IllegalArgumentException("game download link position must not be negative");
        }
    }

    private static void requireDistinctPositions(List<Integer> positions, String subject) {
        if (positions.stream().distinct().count() != positions.size()) {
            throw new IllegalArgumentException(subject + " positions must be unique");
        }
    }
}
