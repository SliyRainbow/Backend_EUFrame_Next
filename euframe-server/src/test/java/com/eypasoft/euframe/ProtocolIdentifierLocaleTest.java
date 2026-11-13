package com.eypasoft.euframe;

import com.eypasoft.euframe.moderation.domain.ReportTargetType;
import com.eypasoft.euframe.objectstorage.pan123.Pan123StorageProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

@ResourceLock(Resources.LOCALE)
class ProtocolIdentifierLocaleTest {
    private Locale originalLocale;

    @BeforeEach
    void useTurkishLocale() {
        originalLocale = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr-TR"));
    }

    @AfterEach
    void restoreLocale() {
        Locale.setDefault(originalLocale);
    }

    @Test
    void reportTargetsKeepTheirProtocolSpelling() {
        assertThat(ReportTargetType.parse("article")).contains(ReportTargetType.ARTICLE);
        assertThat(ReportTargetType.parse("topic")).contains(ReportTargetType.TOPIC);
    }

    @Test
    void storageHostAllowlistUsesLocaleIndependentDnsNames() {
        assertThat(Pan123StorageProperties.parseHostSuffixes("FILE.EXAMPLE.TEST, IMAGES.EXAMPLE.TEST"))
                .containsExactlyInAnyOrder("file.example.test", "images.example.test");
    }
}
