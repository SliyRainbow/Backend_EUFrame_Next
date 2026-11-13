package com.eypasoft.euframe.user.api;

import java.util.Arrays;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 供跨模块查询复用的账号状态 SQL 条件。
 *
 * <p>{@link #inGoodStanding} 允许正常和 {@link AccountStatus#SYSTEM} 账号的内容，排除封禁及未知状态；
 * {@link #isPerson} 排除系统占位账号的统计贡献。登录资格仍由 {@link IdentityAccountView#active()} 判断。</p>
 *
 * <p>查询使用受限账号集合的部分索引。为兼容缺少账号关联的历史内容，账号行不存在时不排除该内容。</p>
 */
public final class AccountStandingSql {

    /**
     * 仅接受代码中声明的带表别名列名，例如 {@code t.author_id}，避免子查询列名解析歧义。
     */
    private static final Pattern QUALIFIED_COLUMN = Pattern.compile("[a-z_][a-z0-9_]*\\.[a-z_][a-z0-9_]*");

    /** 良好状态的取值，从 {@link AccountStatus} 派生（"1, 2"）。改动它要同时改部分索引 idx_user_account_banned 的谓词。 */
    private static final String GOOD_STANDING_CODES = codes(AccountStatus::inGoodStanding);

    /** 不对应真人的取值，从 {@link AccountStatus} 派生（"2"）。改动它要同时改部分索引 idx_user_account_system 的谓词。 */
    private static final String NON_PERSON_CODES = codes(status -> !status.isPerson());

    private AccountStandingSql() { }

    /**
     * @param accountIdColumn 查询里指向账号 id 的列，带表别名，如 {@code a.author_id}
     * @return 该账号没被封禁（或查无此账号）时为真的 SQL 条件；谓词与部分索引 idx_user_account_banned 的一致
     */
    public static String inGoodStanding(String accountIdColumn) {
        return "NOT EXISTS (SELECT 1 FROM identity.user_account banned_account "
                + "WHERE banned_account.id = " + qualified(accountIdColumn)
                + " AND banned_account.status NOT IN (" + GOOD_STANDING_CODES + "))";
    }

    /**
     * 按人数的统计用：「喜欢这部的人也喜欢」数的是人，系统占位账号不是——「历史访客」名下挂着上百位
     * 老站游客的评论，把它当成一个人，几十部毫不相干的作品就成了「被同一个人喜欢」。
     *
     * @param accountIdColumn 同 {@link #inGoodStanding}
     * @return 该账号对应一个真人（或查无此账号）时为真的 SQL 条件；谓词与部分索引 idx_user_account_system 的一致
     */
    public static String isPerson(String accountIdColumn) {
        return "NOT EXISTS (SELECT 1 FROM identity.user_account system_account "
                + "WHERE system_account.id = " + qualified(accountIdColumn)
                + " AND system_account.status IN (" + NON_PERSON_CODES + "))";
    }

    private static String qualified(String accountIdColumn) {
        if (accountIdColumn == null || !QUALIFIED_COLUMN.matcher(accountIdColumn).matches()) {
            throw new IllegalArgumentException("Not a qualified column reference: " + accountIdColumn);
        }
        return accountIdColumn;
    }

    private static String codes(Predicate<AccountStatus> included) {
        return Arrays.stream(AccountStatus.values())
                .filter(included)
                .map(status -> Integer.toString(status.code()))
                .collect(Collectors.joining(", "));
    }
}
