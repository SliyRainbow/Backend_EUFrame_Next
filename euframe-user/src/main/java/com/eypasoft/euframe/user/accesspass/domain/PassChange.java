package com.eypasoft.euframe.user.accesspass.domain;

/** 当前购买命令对通行证做的确定变更；查询中的未知成交事实不进入购买命令。 */
public enum PassChange {
    /** 原来没有（或已到期）：从现在起新开。 */
    GRANT,
    /** 同一分级：从当前到期时刻往后顺延。 */
    EXTEND,
    /** 更高的分级：从现在起替换原来的。 */
    UPGRADE
}
