package com.eypasoft.euframe.content.domain.model;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

public record GameContent(String developer, String engine, LocalDate releaseDate, List<GamePackage> packages) implements ArticleContent {
    public GameContent {
        packages = List.copyOf(Objects.requireNonNull(packages, "packages"));
        if (packages.stream().map(GamePackage::position).distinct().count() != packages.size()) {
            throw new IllegalArgumentException("game package positions must be unique");
        }
    }

    @Override
    public ArticleType type() {
        return ArticleType.GAME;
    }

    public record GamePackage(long id, long assetId, String platform, String architecture, String versionName, int position) {
        public GamePackage {
            if (id <= 0 || assetId <= 0) throw new IllegalArgumentException("game package and asset IDs must be positive");
            if (platform == null || platform.isBlank()) throw new IllegalArgumentException("game platform must not be blank");
            platform = platform.trim();
            architecture = architecture == null || architecture.isBlank() ? "ANY" : architecture.trim();
            if (position < 0) throw new IllegalArgumentException("game package position must not be negative");
        }
    }
}
