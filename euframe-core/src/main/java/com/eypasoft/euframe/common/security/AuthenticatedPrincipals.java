package com.eypasoft.euframe.common.security;

import com.eypasoft.euframe.common.exception.BusinessException;

/**
 * Shared 401 principal and actor ID validation helpers for web controllers and services.
 */
public final class AuthenticatedPrincipals {

    private AuthenticatedPrincipals() {
    }

    public static long requireUserId(AuthenticatedUser user, String defaultMessage) {
        return requireUser(user, defaultMessage).getId();
    }

    public static long requireUserId(AuthenticatedUser user, String messageKey, String defaultMessage) {
        return requireUser(user, messageKey, defaultMessage).getId();
    }

    public static long requirePositiveUserId(AuthenticatedUser user, String defaultMessage) {
        return requirePositiveUser(user, defaultMessage).getId();
    }

    public static long requirePositiveUserId(AuthenticatedUser user, String messageKey, String defaultMessage) {
        return requirePositiveUser(user, messageKey, defaultMessage).getId();
    }

    public static long requireActorId(long actorId) {
        if (actorId <= 0) {
            throw unauthorized("请先登录");
        }
        return actorId;
    }

    public static long requireActorId(Long actorId, String messageKey, String defaultMessage) {
        if (actorId == null || actorId <= 0) {
            throw unauthorized(messageKey, defaultMessage);
        }
        return actorId;
    }

    public static AuthenticatedUser requireUser(AuthenticatedUser user, String defaultMessage) {
        if (user == null || user.getId() == null) {
            throw unauthorized(defaultMessage);
        }
        return user;
    }

    public static AuthenticatedUser requireUser(AuthenticatedUser user, String messageKey, String defaultMessage) {
        if (user == null || user.getId() == null) {
            throw unauthorized(messageKey, defaultMessage);
        }
        return user;
    }

    public static AuthenticatedUser requirePositiveUser(AuthenticatedUser user, String defaultMessage) {
        if (user == null || user.getId() == null || user.getId() <= 0) {
            throw unauthorized(defaultMessage);
        }
        return user;
    }

    public static AuthenticatedUser requirePositiveUser(AuthenticatedUser user, String messageKey, String defaultMessage) {
        if (user == null || user.getId() == null || user.getId() <= 0) {
            throw unauthorized(messageKey, defaultMessage);
        }
        return user;
    }

    public static AuthenticatedAccount requireAccount(AuthenticatedAccount account, String defaultMessage) {
        if (account == null || account.getId() == null) {
            throw unauthorized(defaultMessage);
        }
        return account;
    }

    public static AuthenticatedAccount requireAccount(AuthenticatedAccount account, String messageKey, String defaultMessage) {
        if (account == null || account.getId() == null) {
            throw unauthorized(messageKey, defaultMessage);
        }
        return account;
    }

    public static AuthenticatedAccount requirePositiveAccount(AuthenticatedAccount account, String defaultMessage) {
        if (account == null || account.getId() == null || account.getId() <= 0) {
            throw unauthorized(defaultMessage);
        }
        return account;
    }

    public static AuthenticatedAccount requirePositiveAccount(AuthenticatedAccount account, String messageKey, String defaultMessage) {
        if (account == null || account.getId() == null || account.getId() <= 0) {
            throw unauthorized(messageKey, defaultMessage);
        }
        return account;
    }

    private static BusinessException unauthorized(String defaultMessage) {
        return new BusinessException(401, defaultMessage);
    }

    private static BusinessException unauthorized(String messageKey, String defaultMessage) {
        return new BusinessException(401, messageKey, defaultMessage);
    }
}
