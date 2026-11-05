package com.eypasoft.euframe.architecture;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.security.access.prepost.PreAuthorize;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

@AnalyzeClasses(packages = "com.eypasoft.euframe")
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
            .because("new uploads use media assets; the legacy public image protocol is restricted to FileController");

    @ArchTest
    static final ArchRule applicationPortsMustNotLeakFrameworkAdapters = noClasses()
            .that().resideInAnyPackage("..application.port..", "com.eypasoft.euframe.user.api..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "org.springframework.web..", "org.springframework.data..", "jakarta.servlet..",
                    "jakarta.persistence..", "..adapter.in..", "..adapter.out..");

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
                    "com.eypasoft.euframe.interaction.application.port.in..",
                    "com.eypasoft.euframe.collection.application.port.in..",
                    "com.eypasoft.euframe.moderation.application.port.in..",
                    "com.eypasoft.euframe.moderation.application.port.out..",
                    "com.eypasoft.euframe.moderation.application.query..",
                    "com.eypasoft.euframe.moderation.domain..",
                    "com.eypasoft.euframe.commerce.application.port.in..",
                    "com.eypasoft.euframe.commerce.domain..",
                    "com.eypasoft.euframe.recommendation..application.port.in..",
                    "com.eypasoft.euframe.recommendation..application.query..")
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
                    "com.eypasoft.euframe.message.notification.application..",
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
                    "com.eypasoft.euframe.feed..application..",
                    "com.eypasoft.euframe.feed..domain..",
                    "com.eypasoft.euframe.recommendation..application..",
                    "com.eypasoft.euframe.recommendation..domain..")
            .should().dependOnClassesThat().resideInAnyPackage("..adapter.in..", "..adapter.out..")
            .because("ports and application logic must remain independent from inbound and outbound adapters");

    @ArchTest
    static final ArchRule sharedSupportMustNotDependOnFeatures = noClasses()
            .that().resideInAPackage("com.eypasoft.euframe.common..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "com.eypasoft.euframe.user..",
                    "com.eypasoft.euframe.content..",
                    "com.eypasoft.euframe.message..",
                    "com.eypasoft.euframe.admin..",
                    "com.eypasoft.euframe.search..",
                    "com.eypasoft.euframe.feed..",
                    "com.eypasoft.euframe.recommendation..")
            .because("shared support must not acquire feature-module dependencies");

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

    /**
     * 推荐模块内部的方向：engine 用 history、privacy、feedback、interest，interest 用 feedback，
     * 输入侧要作废会话时依赖 shared 里的端口、由 engine 的适配器实现——谁也不能反过来依赖 engine。
     */
    @ArchTest
    static final ArchRule recommendationFeaturesMustBeFreeOfCycles = slices()
            .matching("com.eypasoft.euframe.recommendation.(*)..")
            .should().beFreeOfCycles()
            .because("the recommendation engine consumes its input features, never the other way round");

    /**
     * 商城子域的方向：product、order 用 merchant，order 用 product，payment、evaluation 用 order，
     * aftersale 用 order 与 payment，settlement 用 order 与 aftersale——应用核心里谁也不能反过来依赖。订单要问现金通道或售后时，经 order 自己定义、
     * payment / aftersale 实现的端口（{@code CashPaymentPort}、{@code AfterSalePort}）；只有入站适配器（控制器）
     * 可以同时调用两边。
     */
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

    /**
     * 迁移区的债务闸门。
     *
     * <p>{@code applicationCoreMustNotDependOnAdapters} 只列了已经合规的包，因此它描述的是现状而不是
     * 目标架构：user 与 message 的 application 层至今直接依赖 JPA adapter，那条规则既发现不了，
     * 也拦不住继续增加。这里把当前数量冻结成上限——可以变少，不允许变多。</p>
     *
     * <p>新增用例必须走端口；只有把已有类改成依赖 port/out 才能下调 {@link #MIGRATION_DEBT_BASELINE}。
     * 下调后请同步改这个常量，让闸门跟着收紧。ledger、notification 已完成出站端口迁移（15 → 13），内容通行证迁出 identity、改走端口（13 → 12）。</p>
     */
    static final int MIGRATION_DEBT_BASELINE = 12;
    private static final java.util.Set<String> KNOWN_ADAPTER_DEPENDENTS = java.util.Set.of(
            "com.eypasoft.euframe.message.chat.application.MessageService",
            "com.eypasoft.euframe.message.danmaku.application.VideoEpisodeDanmakuService",
            "com.eypasoft.euframe.user.growth.application.UserGrowthService",
            "com.eypasoft.euframe.user.growth.application.GrowthAdministrationService",
            "com.eypasoft.euframe.user.identity.application.AccessSessionVerificationService",
            "com.eypasoft.euframe.user.identity.application.UserService",
            "com.eypasoft.euframe.user.identity.application.IdentityAdministrationService",
            "com.eypasoft.euframe.user.identity.application.IdentityAccountDirectoryService",
            "com.eypasoft.euframe.user.identity.application.AuthService",
            "com.eypasoft.euframe.user.identity.application.RefreshSessionService",
            "com.eypasoft.euframe.user.identity.application.LoginResult",
            "com.eypasoft.euframe.user.identity.application.QqOAuthService");

    @ArchTest
    static void migrationAreaMustNotAcquireMoreAdapterDependencies(JavaClasses classes) {
        List<String> violating = classes.stream()
                .filter(type -> type.getPackageName().matches("com\\.eypasoft\\.euframe\\.(user|message)\\..*\\.application(\\..*)?"))
                // 只数顶层类：嵌套的行记录跟着外层类一起迁移，单独计数会让基线难以解读
                .filter(type -> !type.getName().contains("$"))
                .filter(type -> type.getDirectDependenciesFromSelf().stream()
                        .anyMatch(dependency -> dependency.getTargetClass().getPackageName().contains(".adapter.")))
                .map(JavaClass::getName)
                .sorted()
                .toList();

        assertThat(violating)
                .as("user/message 的 application 层不得新增对 adapter 的直接依赖；新增用例请走 port/out")
                .hasSizeLessThanOrEqualTo(MIGRATION_DEBT_BASELINE)
                .isSubsetOf(KNOWN_ADAPTER_DEPENDENTS);
    }

    @ArchTest
    static final ArchRule notificationUseCasesMustNotDependOnPersistenceOrTransport = noClasses()
            .that().resideInAPackage("com.eypasoft.euframe.message.notification.application..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "org.springframework.jdbc..", "org.springframework.data..", "jakarta.persistence..",
                    "com.fasterxml.jackson..", "com.eypasoft.euframe.message.realtime..");

    @ArchTest
    static void existingMigrationClassesMustNotAcquireNewAdapterEdges(JavaClasses classes) throws java.io.IOException {
        var resource = ArchitectureRulesTest.class.getResourceAsStream("/architecture/legacy-adapter-dependencies.txt");
        if (resource == null) throw new IllegalStateException("Missing reviewed adapter dependency baseline");
        java.util.Set<String> allowed;
        try (var reader = new java.io.BufferedReader(new java.io.InputStreamReader(resource, java.nio.charset.StandardCharsets.UTF_8))) {
            allowed = reader.lines().map(String::trim).filter(line -> !line.isEmpty() && !line.startsWith("#"))
                    .collect(java.util.stream.Collectors.toSet());
        }
        var current = classes.stream()
                .filter(type -> type.getPackageName().matches("com\\.eypasoft\\.euframe\\.(user|message)\\..*\\.application(\\..*)?"))
                .filter(type -> !type.getName().contains("$"))
                .flatMap(type -> type.getDirectDependenciesFromSelf().stream())
                .filter(dependency -> dependency.getTargetClass().getPackageName().contains(".adapter."))
                .map(dependency -> dependency.getOriginClass().getName() + " -> " + dependency.getTargetClass().getName())
                .collect(java.util.stream.Collectors.toSet());
        assertThat(current).as("Existing migration classes may retire adapter dependencies, never silently add new ones")
                .isSubsetOf(allowed);
    }
}
