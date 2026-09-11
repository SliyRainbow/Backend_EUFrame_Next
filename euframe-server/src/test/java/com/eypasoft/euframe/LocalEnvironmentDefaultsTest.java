package com.eypasoft.euframe;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class LocalEnvironmentDefaultsTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void discoversWorkspaceEnvironmentFromNestedCodeLocation() throws Exception {
        Path workspace = temporaryDirectory.resolve("workspace");
        Files.createDirectories(workspace.resolve("backend/server/target/classes"));
        Files.writeString(workspace.resolve(".env"), "EUFRAME_JWT_SECRET=secret\n");
        Files.writeString(workspace.resolve(".env.example"), "EUFRAME_JWT_SECRET=\n");
        Files.writeString(workspace.resolve("docker-compose.yml"), "services: {}\n");

        Path result = LocalEnvironmentDefaults.findWorkspaceEnvironment(List.of(
                        temporaryDirectory.resolve("unrelated"),
                        workspace.resolve("backend/server/target/classes")
                ))
                .orElseThrow();

        assertThat(result).isEqualTo(workspace.resolve(".env").toAbsolutePath().normalize());
    }

    @Test
    void parsesStandardDotEnvSyntaxWithoutLoggingSecrets() throws Exception {
        Path environmentFile = temporaryDirectory.resolve(".env");
        Files.writeString(environmentFile, """
                # comment
                EUFRAME_JWT_SECRET="quoted-secret"
                export EUFRAME_DB_USERNAME=database_user
                URL_WITH_EQUALS=https://example.test/path?a=b
                malformed line
                """);

        var values = LocalEnvironmentDefaults.read(environmentFile);

        assertThat(values)
                .containsEntry("EUFRAME_JWT_SECRET", "quoted-secret")
                .containsEntry("EUFRAME_DB_USERNAME", "database_user")
                .containsEntry("URL_WITH_EQUALS", "https://example.test/path?a=b")
                .doesNotContainKey("malformed line");
    }

    @Test
    void discoversWorkspaceEnvironmentFromEuframeWorkspaceMarkers() throws Exception {
        Path workspace = temporaryDirectory.resolve("workspace");
        Files.createDirectories(workspace.resolve("[Backend]euframe-community"));
        Files.createDirectories(workspace.resolve("[Frontend]euframe-community"));
        Files.writeString(workspace.resolve(".env"), "EUFRAME_JWT_SECRET=secret\n");

        Path result = LocalEnvironmentDefaults.findWorkspaceEnvironment(List.of(
                        workspace.resolve("[Backend]euframe-community/euframe-server/target/classes")
                ))
                .orElseThrow();

        assertThat(result).isEqualTo(workspace.resolve(".env").toAbsolutePath().normalize());
    }
}
