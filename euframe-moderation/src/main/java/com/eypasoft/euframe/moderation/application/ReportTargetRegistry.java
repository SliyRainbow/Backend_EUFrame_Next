package com.eypasoft.euframe.moderation.application;

import com.eypasoft.euframe.moderation.application.port.out.ReportTargetResolver;
import com.eypasoft.euframe.moderation.application.port.out.ReportTargetResolver.ReportTarget;
import com.eypasoft.euframe.moderation.domain.ReportTargetType;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 按目标类型汇总各域注册的解析器。
 *
 * Spring 会把所有 {@link ReportTargetResolver} 实现注入进来——某个域没实现，
 * 对应类型就无人认领，举报会被拒绝而不是静默落一条无法展示的工单。
 */
@Component
public class ReportTargetRegistry {

    private final Map<ReportTargetType, ReportTargetResolver> resolvers = new EnumMap<>(ReportTargetType.class);

    public ReportTargetRegistry(List<ReportTargetResolver> registered) {
        for (ReportTargetResolver resolver : registered) {
            ReportTargetResolver previous = resolvers.put(resolver.targetType(), resolver);
            if (previous != null) {
                throw new IllegalStateException(
                        "举报目标类型 " + resolver.targetType() + " 有多个解析器："
                                + previous.getClass().getName() + " 与 " + resolver.getClass().getName());
            }
        }
    }

    public boolean supports(ReportTargetType targetType) {
        return resolvers.containsKey(targetType);
    }

    public Optional<ReportTarget> resolveOne(ReportTargetType targetType, long targetId) {
        ReportTargetResolver resolver = resolvers.get(targetType);
        if (resolver == null) return Optional.empty();
        return Optional.ofNullable(resolver.resolve(List.of(targetId)).get(targetId));
    }

    /** 按类型分组批量解析，每类只打一次查询。 */
    public Map<ReportTargetType, Map<Long, ReportTarget>> resolveAll(
            Map<ReportTargetType, Collection<Long>> idsByType) {
        Map<ReportTargetType, Map<Long, ReportTarget>> result = new EnumMap<>(ReportTargetType.class);
        for (var entry : idsByType.entrySet()) {
            ReportTargetResolver resolver = resolvers.get(entry.getKey());
            if (resolver == null || entry.getValue().isEmpty()) continue;
            result.put(entry.getKey(), resolver.resolve(entry.getValue()));
        }
        return result;
    }
}
