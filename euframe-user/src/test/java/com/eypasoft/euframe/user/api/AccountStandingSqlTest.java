package com.eypasoft.euframe.user.api;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 按账号状态过滤的 SQL 判定只拼写死的、带表别名的列。「没被封禁」：正常账号与系统占位账号都算，其余一律不算；
 * 它和「能不能登录」不是一回事：系统占位账号内容照常展示，但不能登录。「对应一个真人」：只有系统占位账号不算。
 * 用在真实查询里的效果由各模块的集成测试钉住（作品、论坛、评论、弹幕的封禁作者测试）。
 */
class AccountStandingSqlTest {

    @Test
    void countsActiveAndSystemAccountsAsInGoodStanding() {
        assertThat(AccountStandingSql.inGoodStanding("t.author_id")).isEqualTo(
                "NOT EXISTS (SELECT 1 FROM identity.user_account banned_account "
                        + "WHERE banned_account.id = t.author_id AND banned_account.status NOT IN (1, 2))");
    }

    @Test
    void onlySystemAccountsAreNotPeople() {
        assertThat(AccountStandingSql.isPerson("e.user_id")).isEqualTo(
                "NOT EXISTS (SELECT 1 FROM identity.user_account system_account "
                        + "WHERE system_account.id = e.user_id AND system_account.status IN (2))");
        assertThat(AccountStatus.BANNED.isPerson()).isTrue();
        assertThat(AccountStatus.ACTIVE.isPerson()).isTrue();
        assertThat(AccountStatus.SYSTEM.isPerson()).isFalse();
    }

    @Test
    void onlyActiveAccountsCanSignIn() {
        assertThat(account(AccountStatus.ACTIVE.code()).active()).isTrue();
        assertThat(account(AccountStatus.BANNED.code()).active()).isFalse();
        assertThat(account(AccountStatus.SYSTEM.code()).active()).isFalse();
        // 库里认不出的取值按封禁处理
        assertThat(AccountStatus.of(9)).isEqualTo(AccountStatus.BANNED);
        assertThat(AccountStatus.of(null)).isEqualTo(AccountStatus.BANNED);
    }

    @Test
    void acceptsOnlyAQualifiedColumnReference() {
        // 不带别名的列在子查询里会先按 identity.user_account 的列解析
        for (String unsafe : new String[] { null, "", "user_id", "a.author_id OR 1=1", "a.author_id; DROP", "A.author_id", "a.b.c" }) {
            assertThatThrownBy(() -> AccountStandingSql.inGoodStanding(unsafe)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> AccountStandingSql.isPerson(unsafe)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static IdentityAccountView account(int status) {
        return new IdentityAccountView(1L, "u", "n", null, null, "USER", status, 0L, 1);
    }
}
