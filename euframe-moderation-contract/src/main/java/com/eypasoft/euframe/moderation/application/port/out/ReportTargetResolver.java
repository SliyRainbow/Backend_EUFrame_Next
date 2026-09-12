package com.eypasoft.euframe.moderation.application.port.out;

import com.eypasoft.euframe.moderation.domain.ReportTargetType;

import java.util.Collection;
import java.util.Map;

/**
 * 举报目标解析 SPI —— 由各业务域实现，举报中心通过它认识被举报的东西。
 *
 * 这是 moderation 不依赖任何业务模块的关键：content/forum/interaction/user 各自
 * 实现一份（只依赖本 contract），由 Spring 按 {@link #targetType()} 汇总成注册表。
 * 举报中心永远只拿 {@link ReportTarget} 这个展示快照，不 import 任何域的实体。
 */
public interface ReportTargetResolver {

    ReportTargetType targetType();

    /**
     * 批量解析。管理端列一页举报要解析几十个目标，逐个查会打出 N+1。
     * 目标不存在（已删除/已注销）时不放进结果——调用方据此判定"目标已消失"。
     */
    Map<Long, ReportTarget> resolve(Collection<Long> targetIds);

    /** Common batch indexing; selection and visibility rules remain in each domain adapter. */
    static Map<Long, ReportTarget> index(Collection<ReportTarget> targets) {
        return targets.stream().collect(java.util.stream.Collectors.toUnmodifiableMap(ReportTarget::targetId, target -> target));
    }

    /**
     * 被举报对象的展示快照。
     *
     * @param authorId 内容作者 / 被举报用户本人；举报中心据此拦截"举报自己"
     * @param excerpt  管理端列表里展示的一行摘要（标题或正文片段，已是纯文本）
     * @param link     管理端跳转到该目标的站内相对路径；无处可跳时给空串
     */
    record ReportTarget(long targetId, long authorId, String excerpt, String link) { }
}
