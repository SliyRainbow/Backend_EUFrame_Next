package com.eypasoft.euframe;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class ApplicationProfileConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withPropertyValues(
                    "spring.config.location=classpath:application.yml",
                    "SPRING_PROFILES_ACTIVE="
            );

    @Test
    void startsWithoutAnExplicitProfile() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getEnvironment().getActiveProfiles()).isEmpty();
            assertThat(context.getEnvironment().getProperty("springdoc.api-docs.enabled", Boolean.class)).isFalse();
            assertThat(context.getEnvironment().getProperty("springdoc.swagger-ui.enabled", Boolean.class)).isFalse();
            assertThat(context.getEnvironment().getProperty("app.security.cookie-secure", Boolean.class)).isTrue();
            assertThat(context.getEnvironment().getProperty("app.content.media-upload.malware-scan.mode"))
                    .isEqualTo("clamav");
            assertThat(context.getEnvironment().getProperty("spring.task.scheduling.pool.size", Integer.class))
                    .isEqualTo(4);
        });
    }

    @Test
    void developmentProfileExplicitlyEnablesLocalDevelopmentSettings() {
        contextRunner
                .withPropertyValues("SPRING_PROFILES_ACTIVE=dev")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getEnvironment().getActiveProfiles()).containsExactly("dev");
                    assertThat(context.getEnvironment().getProperty("springdoc.api-docs.enabled", Boolean.class))
                            .isTrue();
                    assertThat(context.getEnvironment().getProperty("springdoc.swagger-ui.enabled", Boolean.class))
                            .isTrue();
                    assertThat(context.getEnvironment().getProperty("app.security.cookie-secure", Boolean.class))
                            .isFalse();
                    assertThat(context.getEnvironment().getProperty("app.content.media-upload.malware-scan.mode"))
                            .isEqualTo("disabled");
                });
    }

    @Test
    void previewProfileEnablesApiDocumentationOverSecureCookies() {
        contextRunner
                .withPropertyValues("SPRING_PROFILES_ACTIVE=preview")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getEnvironment().getActiveProfiles()).containsExactly("preview");
                    assertThat(context.getEnvironment().getProperty("server.forward-headers-strategy")).isEqualTo("none");
                    assertThat(context.getEnvironment().getProperty("springdoc.api-docs.enabled", Boolean.class))
                            .isTrue();
                    assertThat(context.getEnvironment().getProperty("springdoc.swagger-ui.enabled", Boolean.class))
                            .isTrue();
                    String swaggerUiVersion = context.getEnvironment().getProperty("springdoc.swagger-ui.version");
                    assertThat(swaggerUiVersion).isEqualTo("5.32.8");
                    assertThat(context.getResource("classpath:/META-INF/resources/webjars/swagger-ui/"
                            + swaggerUiVersion + "/index.html").exists()).isTrue();
                    assertThat(context.getEnvironment().getProperty("app.security.cookie-secure", Boolean.class))
                            .isTrue();
                    assertThat(context.getEnvironment().getProperty("app.security.allowed-origins"))
                            .isEqualTo("https://next.eqmemory.cn,http://localhost:3000,http://127.0.0.1:3000,"
                                    + "http://localhost:3600,http://127.0.0.1:3600,https://eypa-next.csituka.top");
                });
    }

    @Test
    void previewSupportsExplicitMetadataInspectionWithoutAScannerHealthDependency() {
        contextRunner.withPropertyValues("SPRING_PROFILES_ACTIVE=preview",
                        "APP_CONTENT_MEDIA_INSPECTION_MODE=metadata", "APP_CONTENT_MALWARE_SCAN_MODE=disabled",
                        "APP_CONTENT_MEDIA_UPLOAD_SESSION_TTL=PT24H",
                        "EUFRAME_READINESS_CONTRIBUTORS=readinessState,db,redis,rabbit")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getEnvironment().getProperty("app.content.media-upload.inspection-mode"))
                            .isEqualTo("metadata");
                    assertThat(context.getEnvironment().getProperty("app.content.media-upload.malware-scan.mode"))
                            .isEqualTo("disabled");
                    assertThat(context.getEnvironment().getProperty("app.content.media-upload.session-ttl"))
                            .isEqualTo("PT24H");
                    assertThat(context.getEnvironment().getProperty("management.endpoint.health.group.readiness.include"))
                            .isEqualTo("readinessState,db,redis,rabbit");
                });
    }

    @Test
    void productionProfileKeepsApiDocumentationDisabled() {
        contextRunner
                .withPropertyValues("SPRING_PROFILES_ACTIVE=prod")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getEnvironment().getActiveProfiles()).containsExactly("prod");
                    assertThat(context.getEnvironment().getProperty("server.forward-headers-strategy")).isEqualTo("none");
                    assertThat(context.getEnvironment().getProperty("springdoc.api-docs.enabled", Boolean.class))
                            .isFalse();
                    assertThat(context.getEnvironment().getProperty("springdoc.swagger-ui.enabled", Boolean.class))
                            .isFalse();
                    assertThat(context.getEnvironment().getProperty("app.security.cookie-secure", Boolean.class))
                            .isTrue();
                });
    }
}
