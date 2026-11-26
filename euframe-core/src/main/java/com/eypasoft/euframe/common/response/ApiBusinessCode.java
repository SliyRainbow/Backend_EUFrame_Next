package com.eypasoft.euframe.common.response;

/**
 * 需要客户端分支处理的业务码集中登记。
 *
 * <p>分配规则：{@code <HTTP 状态码><两位序号>}，例如 403 下的第 31 号是 {@code 40331}。
 * 普通失败直接用 HTTP 状态码即可，<b>只有</b>客户端必须据此改变行为（跳转、重试、
 * 渲染专门的引导页）时才分配业务码——否则会积累出无人消费的编号。</p>
 *
 * <p>新增业务码必须同时：在这里登记并写明客户端行为、在
 * {@code ApiMessageAdvice} 补默认 messageKey、更新前端对应分支与用例。
 * 不要在各模块里散落重复的字面量常量。</p>
 */
public final class ApiBusinessCode {

    /** 访问令牌过期：客户端单飞刷新后重放原请求，不提示用户。 */
    public static final int ACCESS_EXPIRED = 40101;

    /** 刷新被拒（令牌重用或会话已撤销）：整族已撤销，客户端必须重新登录。 */
    public static final int REFRESH_REJECTED = 40102;

    /** 内容分级受限：渲染登录/申请通行证引导页，区别于「不存在」的 404。 */
    public static final int RATING_RESTRICTED = 40331;

    /** 全站评论功能已关闭：隐藏评论输入区并说明原因，不作为权限不足处理。 */
    public static final int COMMENTS_CLOSED = 40332;

    /** 站点对应功能模块已关闭：前端引导返回可用页面或隐藏入口，区别于账号无权限。 */
    public static final int MODULE_DISABLED = 40333;

    /** 站点处于计划维护模式：前端展示全站维护提示与维护说明，区别于临时网关故障。 */
    public static final int MAINTENANCE_MODE = 50301;

    private ApiBusinessCode() {
    }
}
