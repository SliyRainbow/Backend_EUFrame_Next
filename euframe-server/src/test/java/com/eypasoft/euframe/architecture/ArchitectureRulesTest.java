package com.eypasoft.euframe.architecture;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RestController;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

@AnalyzeClasses(packages = "com.eypasoft.euframe", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureRulesTest {
    @ArchTest
    static final ArchRule presenceUseCaseUsesPortsForRedisAndWebSockets = noClasses()
            .that().resideInAPackage("com.eypasoft.euframe.message.realtime.application..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "..adapter..", "org.springframework.data.redis..", "org.springframework.web.socket..");

    @ArchTest
    static final ArchRule legacyImageStorageMustNotAcquireNewBusinessConsumers = noClasses()
            .that().resideOutsideOfPackages("com.eypasoft.euframe.common.service..", "com.eypasoft.euframe.common.controller")
            .should().dependOnClassesThat().haveFullyQualifiedName("com.eypasoft.euframe.common.service.StorageService")
            .because("new uploads use media assets via euframe-storage-contract SPI; legacy StorageService must not acquire new consumers");

    @ArchTest
    static final ArchRule applicationPortsMustNotLeakFrameworkAdapters = noClasses()
            .that().resideInAnyPackage(
                    "..application.port..",
                    "com.eypasoft.euframe.user.api..",
                    "com.eypasoft.euframe.content.api..",
                    "com.eypasoft.euframe.forum.api..",
                    "com.eypasoft.euframe.engagement.api..",
                    "com.eypasoft.euframe.moderation.spi..",
                    "com.eypasoft.euframe.recommendation.api..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "org.springframework.web..", "org.springframework.data..", "jakarta.servlet..",
                    "jakarta.persistence..", "..adapter.in..", "..adapter.out..");

    @ArchTest
    static final ArchRule databaseOutboundPortsMustNotUseStoragePortSuffix = noClasses()
            .that().resideOutsideOfPackage("com.eypasoft.euframe.objectstorage..")
            .should().haveSimpleNameEndingWith("StoragePort")
            .because("database persistence ports use *PersistencePort or *RepositoryPort; Storage is reserved for object storage SPI");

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
    static final ArchRule protocolCaseNormalizationMustUseAnExplicitLocale = noClasses()
            .that().resideInAPackage("com.eypasoft.euframe..")
            .should().callMethod(String.class, "toLowerCase")
            .orShould().callMethod(String.class, "toUpperCase")
            .because("protocol identifiers must not change with the server's default language");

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
                    "com.eypasoft.euframe.content.api..",
                    "com.eypasoft.euframe.forum.api..",
                    "com.eypasoft.euframe.engagement.api..",
                    "com.eypasoft.euframe.moderation.application.port.in..",
                    "com.eypasoft.euframe.moderation.spi..",
                    "com.eypasoft.euframe.moderation.application.query..",
                    "com.eypasoft.euframe.moderation.domain..",
                    "com.eypasoft.euframe.commerce.application.port.in..",
                    "com.eypasoft.euframe.commerce.domain..",
                    "com.eypasoft.euframe.recommendation.api..",
                    "com.eypasoft.euframe.system.application.port.in..")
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
                    "com.eypasoft.euframe.content.danmaku.application..",
                    "com.eypasoft.euframe.engagement..application..",
                    "com.eypasoft.euframe.engagement..domain..",
                    "com.eypasoft.euframe.forum.application..",
                    "com.eypasoft.euframe.message.notification.application..",
                    "com.eypasoft.euframe.message.chat.application..",
                    "com.eypasoft.euframe.moderation.application..",
                    "com.eypasoft.euframe.commerce.merchant.application..",
                    "com.eypasoft.euframe.commerce.merchant.domain..",
                    "com.eypasoft.euframe.commerce.product.application..",
                    "com.eypasoft.euframe.commerce.product.domain..",
                    "com.eypasoft.euframe.commerce.order.application..",
                    "com.eypasoft.euframe.commerce.order.domain..",
                    "com.eypasoft.euframe.commerce.payment.application..",
                    "com.eypasoft.euframe.commerce.payment.domain..",
                    "com.eypasoft.euframe.commerce.evaluation.application..",
                    "com.eypasoft.euframe.commerce.evaluation.domain..",
                    "com.eypasoft.euframe.commerce.aftersale.application..",
                    "com.eypasoft.euframe.commerce.aftersale.domain..",
                    "com.eypasoft.euframe.commerce.settlement.application..",
                    "com.eypasoft.euframe.commerce.settlement.domain..",
                    "com.eypasoft.euframe.discovery.feed..application..",
                    "com.eypasoft.euframe.discovery.feed..domain..",
                    "com.eypasoft.euframe.recommendation..application..",
                    "com.eypasoft.euframe.recommendation..domain..",
                    "com.eypasoft.euframe.user..application..",
                    "com.eypasoft.euframe.user..domain..",
                    "com.eypasoft.euframe.moderation.domain..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "..adapter.in..", "..adapter.out..", "com.eypasoft.euframe.meilisearch..")
            .because("ports and application logic must remain independent from inbound and outbound adapters");

    @ArchTest
    static final ArchRule sharedSupportMustNotDependOnFeatures = noClasses()
            .that().resideInAPackage("com.eypasoft.euframe.common..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "jakarta.persistence..",
                    "com.eypasoft.euframe.security..",
                    "com.eypasoft.euframe.user..",
                    "com.eypasoft.euframe.content..",
                    "com.eypasoft.euframe.forum..",
                    "com.eypasoft.euframe.commerce..",
                    "com.eypasoft.euframe.engagement..",
                    "com.eypasoft.euframe.moderation..",
                    "com.eypasoft.euframe.system..",
                    "com.eypasoft.euframe.message..",
                    "com.eypasoft.euframe.admin..",
                    "com.eypasoft.euframe.discovery..",
                    "com.eypasoft.euframe.meilisearch..",
                    "com.eypasoft.euframe.recommendation..",
                    "com.eypasoft.euframe.server..")
            .because("shared support must not acquire feature-module or JPA persistence dependencies");

    @ArchTest
    static final ArchRule outboundAdaptersAndRealtimeBusMustNotDependOnInboundWebDtos = noClasses()
            .that().resideInAnyPackage("..adapter.out..", "com.eypasoft.euframe.message.realtime")
            .should().dependOnClassesThat().resideInAPackage("..adapter.in..")
            .because("outbound adapters and realtime event contracts must not couple to inbound web DTOs");

    @ArchTest
    static final ArchRule objectStorageContractsStayVendorNeutral = noClasses()
            .that().resideInAPackage("com.eypasoft.euframe.objectstorage")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "software.amazon.awssdk..",
                    "okhttp3..",
                    "okio..",
                    "com.fasterxml.jackson..",
                    "org.springframework..")
            .because("feature modules program against the storage contract: no vendor SDK, HTTP client, JSON library "
                    + "or framework may leak into it");

    /** Matched by package, so an adapter added in a package of its own is covered without editing this rule. */
    @ArchTest
    static final ArchRule storageUsesOnlyItsContractAndCoreSupport = noClasses()
            .that().resideInAPackage("com.eypasoft.euframe.objectstorage..")
            .should().dependOnClassesThat(resideInAPackage("com.eypasoft.euframe..")
                    .and(not(resideInAnyPackage("com.eypasoft.euframe.objectstorage..", "com.eypasoft.euframe.common.."))))
            .because("storage adapters implement the neutral SPI and may use core support, never a feature module");

    @ArchTest
    static final ArchRule recommendationFeaturesMustBeFreeOfCycles = slices()
            .matching("com.eypasoft.euframe.recommendation.(*)..")
            .should().beFreeOfCycles()
            .because("the recommendation engine consumes its input features, never the other way round");

    @ArchTest
    static final ArchRule commerceSubdomainCoresMustBeFreeOfCycles = slices()
            .matching("com.eypasoft.euframe.commerce.(*).application..")
            .should().beFreeOfCycles()
            .because("commerce subdomains depend in one direction: merchant <- product <- order <- payment <- aftersale"
                    + " <- settlement, and order <- evaluation");

    @ArchTest
    static final ArchRule userBoundedContextsMustBeFreeOfCycles = slices()
            .matching("com.eypasoft.euframe.user.(*)..")
            .should().beFreeOfCycles()
            .because("identity, growth, ledger, decoration, accesspass and theme dependencies must remain directional");

    @ArchTest
    static final ArchRule messageUseCasesMustNotDependOnPersistenceOrTransport = noClasses()
            .that().resideInAnyPackage(
                    "com.eypasoft.euframe.message.notification.application..",
                    "com.eypasoft.euframe.message.chat.application..",
                    "com.eypasoft.euframe.content.danmaku.application..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "org.springframework.jdbc..", "org.springframework.data..", "jakarta.persistence..",
                    "com.fasterxml.jackson..", "com.eypasoft.euframe.message.realtime..");

    @ArchTest
    static final ArchRule userUseCasesMustNotDependOnPersistenceOrTransport = noClasses()
            .that().resideInAnyPackage("com.eypasoft.euframe.user..application..", "com.eypasoft.euframe.user..domain..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "org.springframework.jdbc..", "org.springframework.data..", "jakarta.persistence..", "com.fasterxml.jackson..");
}
