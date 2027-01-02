package com.eypasoft.euframe.moderation.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.moderation.application.port.out.UserSanctionPersistencePort;

/**
 * 处罚与申诉管理权限校验：锁住操作者与目标用户角色快照，校验操作者资格及管理账号保护规则。
 */
final class SanctionPermissionGuard {

    private SanctionPermissionGuard() {
    }

    static void requireManagementPermission(UserSanctionPersistencePort sanctions,
                                            long targetId,
                                            long operatorId,
                                            String unauthorizedMessage) {
        var subjects = sanctions.lockSubjects(targetId, operatorId);
        var actor = subjects.get(operatorId);
        var target = subjects.get(targetId);
        if (actor == null || !actor.active() || (!"ADMIN".equals(actor.role()) && !"EDITOR".equals(actor.role()))) {
            throw new BusinessException(403, unauthorizedMessage);
        }
        if (target == null) {
            throw new BusinessException(404, "用户不存在");
        }
        if ("ADMIN".equals(target.role()) || ("EDITOR".equals(target.role()) && !"ADMIN".equals(actor.role()))) {
            throw new BusinessException(403, "不能处置受保护的管理账号");
        }
    }
}
