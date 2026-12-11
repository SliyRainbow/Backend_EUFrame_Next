package com.eypasoft.euframe.common.model;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UploadCategoryTest {

    @Test
    void normalizesChosenExtensionsToTheCatalogOrder() {
        assertThat(UploadCategory.IMAGE.normalizeExtensions(List.of("WEBP", ".png", "png", " jpg ")))
                .containsExactly("jpg", "png", "webp");
    }

    @Test
    void rejectsExtensionsOutsideTheCatalog() {
        assertThatThrownBy(() -> UploadCategory.IMAGE.normalizeExtensions(List.of("png", "svg", "html")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("svg、html");
    }

    @Test
    void boundsTheSizeLimitBetweenOneMegabyteAndTheCeiling() {
        assertThat(UploadCategory.ARCHIVE.maxBytesFromMegabytes(20480)).isEqualTo(20L * 1024 * 1024 * 1024);
        assertThatThrownBy(() -> UploadCategory.ARCHIVE.maxBytesFromMegabytes(0)).hasMessage("1 到 20480 MB");
        assertThat(UploadCategory.IMAGE.maxBytesFromMegabytes(1024)).isEqualTo(1024L * 1024 * 1024);
        assertThatThrownBy(() -> UploadCategory.IMAGE.maxBytesFromMegabytes(1025)).hasMessage("1 到 1024 MB");
        assertThat(UploadCategory.SITE_IMAGE.defaultMaxBytes()).isEqualTo(UploadCategory.IMAGE.defaultMaxBytes());
    }

    @Test
    void readsTheExtensionOfAFileName() {
        assertThat(UploadCategory.extensionOf("Game-Win64.ZIP")).isEqualTo("zip");
        assertThat(UploadCategory.extensionOf("archive.tar.gz")).isEqualTo("gz");
        assertThat(UploadCategory.extensionOf("README")).isEmpty();
        assertThat(UploadCategory.extensionOf("trailing.")).isEmpty();
        assertThat(UploadCategory.extensionOf("odd.ext-with-dash")).isEmpty();
    }

    @Test
    void describesSizesTheWayAdminsTypeThem() {
        assertThat(UploadCategory.sizeLabel(25L * 1024 * 1024)).isEqualTo("25 MB");
        assertThat(UploadCategory.sizeLabel(2048L * 1024 * 1024)).isEqualTo("2 GB");
        assertThat(UploadCategory.sizeLabel(1536L * 1024 * 1024)).isEqualTo("1536 MB");
    }

    @Test
    void knowsWhichInspectedTypesBelongToACategory() {
        assertThat(UploadCategory.AUDIO.supportsMimeType("audio/x-wav")).isTrue();
        assertThat(UploadCategory.AUDIO.supportsMimeType("video/mp4")).isFalse();
        assertThat(UploadCategory.SUBTITLE.format("SRT")).map(UploadCategory.Format::canonicalMimeType)
                .contains("application/x-subrip");
        assertThat(UploadCategory.SUBTITLE.defaultExtensions()).containsExactly("vtt", "srt", "ass", "ssa");
        assertThat(UploadCategory.LYRICS.defaultExtensions()).containsExactly("lrc", "txt");
    }

    @Test
    void usesUniqueConfigurationKeys() {
        assertThat(UploadCategory.fromKey("siteImage")).contains(UploadCategory.SITE_IMAGE);
        assertThat(UploadCategory.fromKey("other")).isEmpty();
        assertThat(java.util.Arrays.stream(UploadCategory.values()).map(UploadCategory::key).distinct().count())
                .isEqualTo(UploadCategory.values().length);
    }

    @Test
    void completesAPolicyWithDefaultsForCategoriesNobodyConfigured() {
        UploadPolicy policy = new UploadPolicy(Map.of(UploadCategory.VIDEO, new UploadPolicy.Rule(List.of("mp4"), 1024)));

        assertThat(policy.rules()).hasSize(UploadCategory.values().length);
        assertThat(policy.rule(UploadCategory.VIDEO).allows("MP4")).isTrue();
        assertThat(policy.rule(UploadCategory.VIDEO).allows("webm")).isFalse();
        assertThat(policy.rule(UploadCategory.IMAGE)).isEqualTo(UploadPolicy.Rule.defaults(UploadCategory.IMAGE));
        assertThat(new UploadPolicy.Rule(List.of(), 1).closed()).isTrue();
    }

    @Test
    void siteImagesShareTheImageRuleEvenIfACallerSuppliesARetiredSeparateRule() {
        UploadPolicy policy = new UploadPolicy(Map.of(
                UploadCategory.IMAGE, new UploadPolicy.Rule(List.of("png"), 1024L * 1024 * 1024),
                UploadCategory.SITE_IMAGE, new UploadPolicy.Rule(List.of("jpg"), 1024)));
        assertThat(policy.rule(UploadCategory.SITE_IMAGE)).isEqualTo(policy.rule(UploadCategory.IMAGE));
        assertThat(UploadCategory.normalizeSupportedExtensions(List.of(".APK", "PNG", "apk", "txt")))
                .containsExactly("png", "txt", "apk");
        assertThat(UploadCategory.supportedExtensions()).doesNotHaveDuplicates();
    }
}
