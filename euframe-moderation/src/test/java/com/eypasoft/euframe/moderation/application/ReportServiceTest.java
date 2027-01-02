package com.eypasoft.euframe.moderation.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.moderation.application.port.in.ManageReportsUseCase.Resolution;
import com.eypasoft.euframe.moderation.application.port.in.UserSanctionQuery;
import com.eypasoft.euframe.moderation.application.port.out.ModerationNotificationPort;
import com.eypasoft.euframe.moderation.application.port.out.ModerationNotificationPort.ReportHandledNotice;
import com.eypasoft.euframe.moderation.application.port.out.ReportPersistencePort;
import com.eypasoft.euframe.moderation.application.port.out.ReportPersistencePort.ReportRecord;
import com.eypasoft.euframe.moderation.spi.ReportTargetResolver;
import com.eypasoft.euframe.moderation.spi.ReportTargetResolver.ReportTarget;
import com.eypasoft.euframe.moderation.domain.ReportTargetType;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 举报中心：目标解析、举报自己的拦截、跨域列表组装、处置幂等。 */
class ReportServiceTest {

    private static final long REPORTER = 21L;
    private static final long AUTHOR = 7L;
    private static final long OPERATOR = 99L;

    private final ReportPersistencePort reports = mock(ReportPersistencePort.class);
    private final IdentityAccountDirectory accounts = mock(IdentityAccountDirectory.class);
    private final ModerationNotificationPort notifications = mock(ModerationNotificationPort.class);

    /** 只认领 TOPIC 的解析器，用来验证"未被认领的类型"走拒绝分支。 */
    private static ReportTargetResolver topicResolver(Map<Long, ReportTarget> data) {
        return new ReportTargetResolver() {
            @Override
            public ReportTargetType targetType() {
                return ReportTargetType.TOPIC;
            }

            @Override
            public Map<Long, ReportTarget> resolve(Collection<Long> targetIds) {
                return data;
            }
        };
    }

    /** 谁都没被禁言：列表只用它标注 targetAuthorMuted。 */
    private UserSanctionQuery noSanctions() {
        UserSanctionQuery sanctions = mock(UserSanctionQuery.class);
        when(sanctions.findActiveMute(anyLong())).thenReturn(Optional.empty());
        return sanctions;
    }

    private ReportService service(ReportTargetResolver... resolvers) {
        when(accounts.findByIds(any())).thenReturn(Map.of());
        return new ReportService(reports, new ReportTargetRegistry(List.of(resolvers)), accounts, noSanctions(), notifications);
    }

    // ---------- 提交 ----------

    @Test
    void submitsAReportAgainstAResolvableTarget() {
        ReportService service = service(topicResolver(
                Map.of(42L, new ReportTarget(42L, AUTHOR, "标题", "/community/topic/42"))));

        service.submit(REPORTER, ReportTargetType.TOPIC, 42L, "spam", "  广告  ");

        verify(reports).insert("TOPIC", 42L, REPORTER, "SPAM", "广告");
    }

    @Test
    void rejectsTargetTypesNoDomainClaims() {
        // 没有 USER 解析器 —— 宁可拒绝，也不要落一条管理端展示不出来的工单
        ReportService service = service(topicResolver(Map.of()));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.submit(REPORTER, ReportTargetType.USER, 1L, "SPAM", ""));

        assertEquals(400, error.getStatus());
        verify(reports, never()).insert(anyString(), anyLong(), anyLong(), anyString(), anyString());
    }

    @Test
    void rejectsTargetsThatDoNotExist() {
        ReportService service = service(topicResolver(Map.of()));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.submit(REPORTER, ReportTargetType.TOPIC, 42L, "SPAM", ""));

        assertEquals(404, error.getStatus());
    }

    @Test
    void refusesToLetPeopleReportTheirOwnContent() {
        ReportService service = service(topicResolver(
                Map.of(42L, new ReportTarget(42L, REPORTER, "标题", ""))));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.submit(REPORTER, ReportTargetType.TOPIC, 42L, "SPAM", ""));

        assertEquals(400, error.getStatus());
        verify(reports, never()).insert(anyString(), anyLong(), anyLong(), anyString(), anyString());
    }

    @Test
    void rejectsReasonsOutsideTheWhitelist() {
        ReportService service = service(topicResolver(
                Map.of(42L, new ReportTarget(42L, AUTHOR, "标题", ""))));

        assertThrows(BusinessException.class,
                () -> service.submit(REPORTER, ReportTargetType.TOPIC, 42L, "BECAUSE_I_SAY_SO", ""));
    }

    @Test
    void rejectsOverlongDetail() {
        ReportService service = service(topicResolver(
                Map.of(42L, new ReportTarget(42L, AUTHOR, "标题", ""))));

        assertThrows(BusinessException.class,
                () -> service.submit(REPORTER, ReportTargetType.TOPIC, 42L, "SPAM", "x".repeat(501)));
    }

    // ---------- 列表 ----------

    @Test
    void marksTargetsThatHaveSinceDisappeared() {
        // 举报单还在，但内容已被删 —— 处置人需要知道"东西已经没了"
        when(reports.count(any(), any())).thenReturn(1L);
        when(reports.page(any(), any(), anyLong(), anyInt()))
                .thenReturn(List.of(record(1L, "TOPIC", 42L, "OPEN")));
        ReportService service = service(topicResolver(Map.of()));

        var item = service.list(null, null, 1, 20).content().getFirst();

        assertTrue(item.targetMissing());
        assertEquals("", item.targetExcerpt());
    }

    @Test
    void fillsExcerptAndLinkFromTheOwningDomain() {
        when(reports.count(any(), any())).thenReturn(1L);
        when(reports.page(any(), any(), anyLong(), anyInt()))
                .thenReturn(List.of(record(1L, "TOPIC", 42L, "OPEN")));
        ReportService service = service(topicResolver(
                Map.of(42L, new ReportTarget(42L, AUTHOR, "被举报的标题", "/community/topic/42"))));

        var item = service.list("OPEN", "TOPIC", 1, 20).content().getFirst();

        assertFalse(item.targetMissing());
        assertEquals("被举报的标题", item.targetExcerpt());
        assertEquals("/community/topic/42", item.targetLink());
    }

    @Test
    void resolvesReporterNamesFromIdentity() {
        when(reports.count(any(), any())).thenReturn(1L);
        when(reports.page(any(), any(), anyLong(), anyInt()))
                .thenReturn(List.of(record(1L, "TOPIC", 42L, "OPEN")));
        when(accounts.findByIds(any())).thenReturn(Map.of(
                REPORTER, new IdentityAccountView(REPORTER, "reporter", "举报人", null, null, "USER", 1, 0L, 1)));
        ReportService service = new ReportService(
                reports,
                new ReportTargetRegistry(List.of(topicResolver(
                        Map.of(42L, new ReportTarget(42L, AUTHOR, "标题", ""))))),
                accounts,
                noSanctions(),
                notifications);

        var item = service.list(null, null, 1, 20).content().getFirst();

        assertEquals("举报人", item.reporterName());
    }

    @Test
    void rejectsUnknownStatusOrTargetTypeFilters() {
        ReportService service = service(topicResolver(Map.of()));

        assertThrows(BusinessException.class, () -> service.list("NOPE", null, 1, 20));
        assertThrows(BusinessException.class, () -> service.list(null, "NOPE", 1, 20));
        verify(reports, never()).page(any(), any(), anyLong(), anyInt());
    }

    // ---------- 处置 ----------

    @Test
    void handlesAnOpenReport() {
        when(reports.findById(5L)).thenReturn(Optional.of(record(5L, "TOPIC", 42L, "OPEN")));
        when(reports.markHandled(eq(5L), eq("RESOLVED"), anyString(), eq(OPERATOR))).thenReturn(true);
        ReportService service = service(topicResolver(Map.of()));

        service.handle(5L, Resolution.RESOLVED, "已删帖", OPERATOR);

        verify(reports).markHandled(5L, "RESOLVED", "已删帖", OPERATOR);
        verify(notifications).publishReportHandled(new ReportHandledNotice(
                REPORTER, 5L, "TOPIC", 42L, "SPAM", "RESOLVED", "已删帖"));
    }

    @Test
    void listsMyReportsWithoutExposingModeratorIdentity() {
        Instant createdAt = Instant.parse("2026-12-01T10:00:00Z");
        Instant handledAt = Instant.parse("2026-12-01T12:00:00Z");
        when(reports.countByReporter(REPORTER, "RESOLVED")).thenReturn(1L);
        when(reports.pageByReporter(REPORTER, "RESOLVED", 0L, 20)).thenReturn(List.of(
                new ReportRecord(11L, "TOPIC", 42L, REPORTER, "SPAM", "广告",
                        "RESOLVED", OPERATOR, "已处理违规内容", handledAt, createdAt)));
        ReportService service = service(topicResolver(
                Map.of(42L, new ReportTarget(42L, AUTHOR, "被举报的标题", "/community/topic/42"))));

        var page = service.listMine(REPORTER, "resolved", 1, 20);

        assertEquals(1L, page.totalElements());
        var item = page.content().getFirst();
        assertEquals(11L, item.id());
        assertEquals("TOPIC", item.targetType());
        assertEquals(42L, item.targetId());
        assertEquals("被举报的标题", item.targetExcerpt());
        assertEquals("/community/topic/42", item.targetLink());
        assertFalse(item.targetMissing());
        assertEquals("SPAM", item.reason());
        assertEquals("RESOLVED", item.status());
        assertEquals("已处理违规内容", item.handleNote());
        assertEquals(createdAt, item.createdAt());
        assertEquals(handledAt, item.handledAt());
    }

    @Test
    void listMineRejectsUnknownStatusFilter() {
        ReportService service = service(topicResolver(Map.of()));
        assertThrows(BusinessException.class, () -> service.listMine(REPORTER, "INVALID", 1, 20));
        verify(reports, never()).pageByReporter(anyLong(), any(), anyLong(), anyInt());
    }

    @Test
    void listMineSkipsCountOnPartialFirstPage() {
        when(reports.pageByReporter(REPORTER, "OPEN", 0L, 20))
                .thenReturn(List.of(record(1L, "TOPIC", 42L, "OPEN")));
        ReportService service = service(topicResolver(Map.of()));

        var page = service.listMine(REPORTER, "OPEN", 1, 20);

        assertEquals(1L, page.totalElements());
        assertEquals(1, page.content().size());
        verify(reports, never()).countByReporter(anyLong(), any());
    }

    @Test
    void listMineCountsOnFullFirstPageAndLaterPages() {
        when(reports.pageByReporter(REPORTER, "OPEN", 0L, 2))
                .thenReturn(List.of(record(2L, "TOPIC", 42L, "OPEN"), record(1L, "TOPIC", 43L, "OPEN")));
        when(reports.countByReporter(REPORTER, "OPEN")).thenReturn(5L);
        when(reports.pageByReporter(REPORTER, "OPEN", 2L, 2))
                .thenReturn(List.of(record(3L, "TOPIC", 44L, "OPEN")));
        ReportService service = service(topicResolver(Map.of()));

        var firstPage = service.listMine(REPORTER, "OPEN", 1, 2);
        var secondPage = service.listMine(REPORTER, "OPEN", 2, 2);

        assertEquals(5L, firstPage.totalElements());
        assertEquals(5L, secondPage.totalElements());
        verify(reports).pageByReporter(REPORTER, "OPEN", 0L, 2);
        verify(reports).pageByReporter(REPORTER, "OPEN", 2L, 2);
    }

    @Test
    void listMineSkipsCountAndTargetResolutionOnEmptyFirstPage() {
        ReportTargetRegistry targetsMock = mock(ReportTargetRegistry.class);
        when(reports.pageByReporter(REPORTER, null, 0L, 20)).thenReturn(List.of());
        ReportService service = new ReportService(reports, targetsMock, accounts, noSanctions(), notifications);

        var page = service.listMine(REPORTER, null, 1, 20);

        assertTrue(page.content().isEmpty());
        assertEquals(0L, page.totalElements());
        verify(reports, never()).countByReporter(anyLong(), any());
        verify(targetsMock, never()).resolveAll(any());
    }

    @Test
    void listMineCountsButSkipsTargetResolutionOnEmptyLaterPage() {
        ReportTargetRegistry targetsMock = mock(ReportTargetRegistry.class);
        when(reports.pageByReporter(REPORTER, "OPEN", 20L, 20)).thenReturn(List.of());
        when(reports.countByReporter(REPORTER, "OPEN")).thenReturn(7L);
        ReportService service = new ReportService(reports, targetsMock, accounts, noSanctions(), notifications);

        var page = service.listMine(REPORTER, "OPEN", 2, 20);

        assertTrue(page.content().isEmpty());
        assertEquals(7L, page.totalElements());
        verify(reports).countByReporter(REPORTER, "OPEN");
        verify(targetsMock, never()).resolveAll(any());
    }

    @Test
    void listSkipsCountOnPartialFirstPage() {
        when(reports.page("OPEN", "TOPIC", 0L, 20))
                .thenReturn(List.of(record(1L, "TOPIC", 42L, "OPEN")));
        ReportService service = service(topicResolver(Map.of()));

        var page = service.list("OPEN", "TOPIC", 1, 20);

        assertEquals(1L, page.totalElements());
        assertEquals(1, page.content().size());
        verify(reports, never()).count(any(), any());
    }

    @Test
    void listCountsOnFullFirstPageAndLaterPages() {
        when(reports.page("OPEN", null, 0L, 2))
                .thenReturn(List.of(record(2L, "TOPIC", 42L, "OPEN"), record(1L, "TOPIC", 43L, "OPEN")));
        when(reports.count("OPEN", null)).thenReturn(9L);
        when(reports.page("OPEN", null, 2L, 2))
                .thenReturn(List.of(record(3L, "TOPIC", 44L, "OPEN")));
        ReportService service = service(topicResolver(Map.of()));

        var firstPage = service.list("OPEN", null, 1, 2);
        var secondPage = service.list("OPEN", null, 2, 2);

        assertEquals(9L, firstPage.totalElements());
        assertEquals(9L, secondPage.totalElements());
        verify(reports).page("OPEN", null, 0L, 2);
        verify(reports).page("OPEN", null, 2L, 2);
    }

    @Test
    void listSkipsCountAndDownstreamEnrichmentOnEmptyFirstPage() {
        ReportTargetRegistry targetsMock = mock(ReportTargetRegistry.class);
        UserSanctionQuery sanctionsMock = mock(UserSanctionQuery.class);
        when(reports.page("OPEN", "TOPIC", 0L, 20)).thenReturn(List.of());
        ReportService service = new ReportService(reports, targetsMock, accounts, sanctionsMock, notifications);

        var page = service.list("OPEN", "TOPIC", 1, 20);

        assertTrue(page.content().isEmpty());
        assertEquals(0L, page.totalElements());
        verify(reports, never()).count(any(), any());
        verify(targetsMock, never()).resolveAll(any());
        verify(accounts, never()).findByIds(any());
        verify(sanctionsMock, never()).findMutedUserIds(any());
    }

    @Test
    void listCountsButSkipsDownstreamEnrichmentOnEmptyLaterPage() {
        ReportTargetRegistry targetsMock = mock(ReportTargetRegistry.class);
        UserSanctionQuery sanctionsMock = mock(UserSanctionQuery.class);
        when(reports.page("OPEN", null, 20L, 20)).thenReturn(List.of());
        when(reports.count("OPEN", null)).thenReturn(12L);
        ReportService service = new ReportService(reports, targetsMock, accounts, sanctionsMock, notifications);

        var page = service.list("OPEN", null, 2, 20);

        assertTrue(page.content().isEmpty());
        assertEquals(12L, page.totalElements());
        verify(reports).count("OPEN", null);
        verify(targetsMock, never()).resolveAll(any());
        verify(accounts, never()).findByIds(any());
        verify(sanctionsMock, never()).findMutedUserIds(any());
    }

    @Test
    void refusesToHandleAnAlreadyClosedReport() {
        when(reports.findById(5L)).thenReturn(Optional.of(record(5L, "TOPIC", 42L, "RESOLVED")));
        ReportService service = service(topicResolver(Map.of()));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.handle(5L, Resolution.DISMISSED, null, OPERATOR));

        assertEquals(400, error.getStatus());
        verify(reports, never()).markHandled(anyLong(), anyString(), anyString(), anyLong());
        verify(notifications, never()).publishReportHandled(any());
    }

    @Test
    void summaryAddsUpTheOpenCountsPerTargetType() {
        when(reports.countOpenByTargetType()).thenReturn(Map.of("TOPIC", 3L, "COMMENT", 2L));
        ReportService service = service(topicResolver(Map.of()));

        var summary = service.summary();

        assertEquals(5L, summary.openTotal());
        assertEquals(3L, summary.openByTargetType().get("TOPIC"));
    }

    // ---------- 注册表 ----------

    @Test
    void refusesTwoResolversClaimingTheSameTargetType() {
        assertThrows(IllegalStateException.class, () -> new ReportTargetRegistry(
                List.of(topicResolver(Map.of()), topicResolver(Map.of()))));
    }

    private static ReportRecord record(long id, String targetType, long targetId, String status) {
        return new ReportRecord(id, targetType, targetId, REPORTER, "SPAM", "广告",
                status, null, "", null, Instant.EPOCH);
    }
}
