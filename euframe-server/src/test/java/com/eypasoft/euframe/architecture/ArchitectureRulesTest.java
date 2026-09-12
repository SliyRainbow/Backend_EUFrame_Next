package com.eypasoft.euframe.architecture;

import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.security.access.prepost.PreAuthorize;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

@AnalyzeClasses(packages = "com.eypasoft.euframe")
class ArchitectureRulesTest {

    @ArchTest
    static final ArchRule adminControllersMustDeclareMethodAuthorization = classes()
            .that().resideInAPackage("com.eypasoft.euframe.admin.controller")
            .and().areAnnotatedWith(RestController.class)
            .should().beAnnotatedWith(PreAuthorize.class)
            .because("backoffice authorization must survive URL matcher changes");

    @ArchTest
    static final ArchRule productionCodeMustNotUseAutowiredFieldInjection = fields()
            .that().areDeclaredInClassesThat().resideInAPackage("com.eypasoft.euframe..")
            .should().notBeAnnotatedWith(Autowired.class)
            .because("dependencies must be explicit constructor parameters");

    @ArchTest
    static final ArchRule controllersMustNotAccessRepositoriesDirectly = noClasses()
            .that().areAnnotatedWith(RestController.class)
            .should().dependOnClassesThat().resideInAnyPackage(
                    "..repository..",
                    "..adapter.out.persistence..")
            .because("web adapters must call application services or use cases instead of persistence APIs");

    @ArchTest
    static final ArchRule userPersistenceMustStayInsideUserModule = noClasses()
            .that().resideOutsideOfPackage("com.eypasoft.euframe.user..")
            .should().dependOnClassesThat().resideInAPackage(
                    "com.eypasoft.euframe.user..adapter.out.persistence..")
            .because("other modules must use user-contract APIs instead of user persistence types");

    @ArchTest
    static final ArchRule messagePersistenceMustStayInsideMessageModule = noClasses()
            .that().resideOutsideOfPackage("com.eypasoft.euframe.message..")
            .should().dependOnClassesThat().resideInAPackage(
                    "com.eypasoft.euframe.message..adapter.out.persistence..")
            .because("message persistence is private to the message module");

    @ArchTest
    static final ArchRule publicApiMustNotExposePersistence = noClasses()
            .that().resideInAnyPackage(
                    "com.eypasoft.euframe.user.api..",
                    "com.eypasoft.euframe.user.dto..",
                    "com.eypasoft.euframe.content.application.port.in..",
                    "com.eypasoft.euframe.content.application.query..",
                    "com.eypasoft.euframe.content.domain.model..",
                    "com.eypasoft.euframe.forum.application.port.in..",
                    "com.eypasoft.euframe.forum.application.query..",
                    "com.eypasoft.euframe.moderation.application.port.in..",
                    "com.eypasoft.euframe.moderation.application.port.out..",
                    "com.eypasoft.euframe.moderation.application.query..",
                    "com.eypasoft.euframe.moderation.domain..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "jakarta.persistence..",
                    "org.hibernate..",
                    "..repository..",
                    "..adapter.out.persistence..")
            .because("cross-module API artifacts must remain persistence independent");

    @ArchTest
    static final ArchRule applicationCoreMustNotDependOnAdapters = noClasses()
            .that().resideInAnyPackage(
                    "com.eypasoft.euframe.content.application..",
                    "com.eypasoft.euframe.content.domain..",
                    "com.eypasoft.euframe.interaction.application..",
                    "com.eypasoft.euframe.collection.application..",
                    "com.eypasoft.euframe.forum.application..",
                    "com.eypasoft.euframe.moderation.application..")
            .should().dependOnClassesThat().resideInAnyPackage("..adapter.in..", "..adapter.out..")
            .because("ports and application logic must remain independent from inbound and outbound adapters");

    @ArchTest
    static final ArchRule sharedSupportMustNotDependOnFeatures = noClasses()
            .that().resideInAnyPackage(
                    "com.eypasoft.euframe.common..",
                    "com.eypasoft.euframe.storage..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "com.eypasoft.euframe.user..",
                    "com.eypasoft.euframe.content..",
                    "com.eypasoft.euframe.message..",
                    "com.eypasoft.euframe.admin..",
                    "com.eypasoft.euframe.search..")
            .because("shared support must not acquire feature-module dependencies");

    @ArchTest
    static final ArchRule objectStorageContractsMustNotDependOnVendorSdksOrSpringWeb = noClasses()
            .that().resideInAPackage("com.eypasoft.euframe.objectstorage")
            .and().resideOutsideOfPackage("com.eypasoft.euframe.objectstorage.s3..")
            .and().resideOutsideOfPackage("com.eypasoft.euframe.objectstorage.local..")
            .and().resideOutsideOfPackage("com.eypasoft.euframe.objectstorage.pan123..")
            .and().resideOutsideOfPackage("com.eypasoft.euframe.objectstorage.internal..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "software.amazon.awssdk..",
                    "okhttp3..",
                    "org.springframework.web..")
            .because("storage contracts must remain vendor-neutral and usable by feature modules without SDK leakage");

    @ArchTest
    static final ArchRule storageAdaptersMustNotDependOnFeatureModules = noClasses()
            .that().resideInAnyPackage(
                    "com.eypasoft.euframe.objectstorage.s3..",
                    "com.eypasoft.euframe.objectstorage.local..",
                    "com.eypasoft.euframe.objectstorage.pan123..",
                    "com.eypasoft.euframe.objectstorage.internal..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "com.eypasoft.euframe.content..",
                    "com.eypasoft.euframe.user..",
                    "com.eypasoft.euframe.admin..",
                    "com.eypasoft.euframe.message..")
            .because("storage adapters implement the neutral SPI and must not acquire business-module dependencies");

    @ArchTest
    static final ArchRule userBoundedContextsMustBeFreeOfCycles = slices()
            .matching("com.eypasoft.euframe.user.(*)..")
            .should().beFreeOfCycles()
            .because("identity, growth and ledger dependencies must remain directional");
}
