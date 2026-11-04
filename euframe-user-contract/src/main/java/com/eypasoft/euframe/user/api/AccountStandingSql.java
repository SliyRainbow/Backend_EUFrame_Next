package com.eypasoft.euframe.user.api;

import java.util.Arrays;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 按账号状态过滤的 SQL 判定，其它模块拼进自己的查询：
 * <ul>
 *   <li>{@link #inGoodStanding}「没被封禁」：屏蔽封禁账号发的内容（作品、论坛帖子与楼层、作品评论、弹幕）；</li>
 *   <li>{@link #isPerson}「对应一个真人」：按人数的统计（推荐的协同过滤）不数系统占位账号。</li>
 * </ul>
 *
 * <p>「良好状态」只看有没有被封禁：正常账号与系统占位账号都算（后者不能登录，但名下内容照常展示，
 * 见 {@link AccountStatus#SYSTEM}）；封禁与库里认不出的取值都不算，失败方向是收紧。
 * 这和「能不能登录」（{@link IdentityAccountView#active()}，只有正常账号）是两件事。
 * 账号状态归用户模块，判定只写在这里；别的模块拼进自己的 SQL，不各写一份 status 条件。
 * 这是登记过的跨模块只读依赖（docs/DATABASE_CHANGE_GUIDE.md「跨限界上下文的共享表」）。</p>
 *
 * <p>两个判定都写成「不存在那一小类的这个账号」而不是「存在正常的这个账号」：被封禁的、系统占位的
 * 都只是极少数，各有一个只收这些行的部分索引（idx_user_account_banned、idx_user_account_system），
 * 反连接查的是一个很小的集合，不随全站账号数增长。账号行不存在时（论坛的作者列没有外键，
 * 老站迁来的数据可能对不上）按良好、按真人处理：只排除确实是那一类的，不误伤历史数据。</p>
 */
public final class AccountStandingSql {

    /**
     * 只接受写死在代码里、带表别名的列（如 {@code t.author_id}）。不带别名的列名在子查询里会先按
     * identity.user_account 的列解析，哪天那张表加了同名列，条件就悄悄变成跟自己比。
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
