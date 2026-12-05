package com.eypasoft.euframe.architecture;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/** Executable prerequisites for the exact Spring MVC assessments in config/dependency-exposure.json. */
class MvcDependencyExposureTest {
    private static final JavaClasses APPLICATION = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.eypasoft.euframe");

    @Test
    void doesNotUseXsltViews() {
        noClasses().should().dependOnClassesThat()
                .resideInAPackage("org.springframework.web.servlet.view.xslt..")
                .because("CVE-2026-47884 requires XsltView; adding it requires a patched framework and reassessment")
                .check(APPLICATION);
    }

    @Test
    void doesNotRenderSseFragments() {
        noClasses().should().dependOnClassesThat()
                .haveNameMatching("org\\.springframework\\.web\\.servlet\\.(mvc\\.method\\.annotation\\.SseEmitter"
                        + "|view\\.FragmentsRendering)(\\$.*)?")
                .because("CVE-2026-47890 requires SSE view fragments; real-time delivery uses STOMP")
                .check(APPLICATION);
    }

    @Test
    void doesNotUseEscapedErrors() {
        noClasses().should().dependOnClassesThat()
                .haveNameMatching("org\\.springframework\\.web\\.(bind\\.EscapedErrors"
                        + "|servlet\\.support\\.BindStatus)(\\$.*)?")
                .because("CVE-2026-59281 requires EscapedErrors HTML form binding; API errors serialize as JSON")
                .check(APPLICATION);
    }
}
