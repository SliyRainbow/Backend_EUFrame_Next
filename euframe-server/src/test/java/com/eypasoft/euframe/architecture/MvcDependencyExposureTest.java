package com.eypasoft.euframe.architecture;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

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

    @Test
    void doesNotUseFunctionalSse() {
        noClasses().should().dependOnClassesThat()
                .resideInAPackage("org.springframework.web.servlet.function..")
                .because("CVE-2026-59313 concerns the functional MVC SSE writer")
                .check(APPLICATION);
    }

    @Test
    void doesNotUsePropertyPathBinding() {
        noClasses().should().dependOnClassesThat()
                .haveNameMatching("org\\.springframework\\.(beans\\.(BeanWrapper.*|DirectFieldAccessor|PropertyAccessorFactory)"
                        + "|validation\\.DataBinder|web\\.bind\\.(.*DataBinder|annotation\\.(ModelAttribute|InitBinder))|util\\.AutoPopulatingList)")
                .because("user-defined property paths and self-populating lists require a fresh binding review")
                .check(APPLICATION);
    }

    @Test
    void doesNotUseBootRequestMatchers() {
        noClasses().should().dependOnClassesThat()
                .haveNameMatching("org\\.springframework\\.boot\\..*\\.(EndpointRequest|PathRequest)(\\$.*)?")
                .because("CVE-2026-59414 concerns the Boot actuator and static resource matchers")
                .check(APPLICATION);
    }

    @Test
    void doesNotBindOrEvaluateExpressionMatchers() {
        noClasses().should().dependOnClassesThat()
                .haveNameMatching("org\\.springframework\\.security\\.web\\.util\\.matcher\\.(ELRequestMatcher|RequestMatcher|RequestMatcherEditor)")
                .because("CVE-2026-59273 concerns binding or evaluating request matcher expressions")
                .check(APPLICATION);
    }

    @Test
    void doesNotUseAffectedAuthenticationComponents() {
        noClasses().should().dependOnClassesThat()
                .haveNameMatching("org\\.springframework\\.security\\..*\\.(DigestAuthenticationFilter|KeyBasedPersistenceTokenService"
                        + "|BalloonHashingPassword4jPasswordEncoder|Pbkdf2Password4jPasswordEncoder|InMemoryOAuth2AuthorizationService)")
                .because("these are the comparison sites identified by CVE-2026-59276")
                .check(APPLICATION);
    }

    @Test
    void doesNotCallReactorTimeoutOperators() {
        var calls = APPLICATION.stream().flatMap(type -> type.getAccessesFromSelf().stream())
                .filter(access -> access.getTargetOwner().getName().equals("reactor.core.publisher.Flux"))
                .filter(access -> access.getName().equals("bufferTimeout") || access.getName().equals("windowTimeout"));
        assertThat(calls).as("Flux timeout operators require a review of fair backpressure").isEmpty();
    }

    @Test
    void onlyJwtUtilConstructsTokenParsers() {
        noClasses().that().doNotHaveFullyQualifiedName("com.eypasoft.euframe.security.JwtUtil")
                .should().dependOnClassesThat().haveNameMatching("io\\.jsonwebtoken\\.(Jwts|JwtParser|JwtParserBuilder|impl\\..*)")
                .because("every token must go through the same JWS-only parser with decompression disabled")
                .check(APPLICATION);
    }
}
