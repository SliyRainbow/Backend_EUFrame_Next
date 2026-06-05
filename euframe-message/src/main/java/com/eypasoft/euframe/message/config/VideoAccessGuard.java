package com.eypasoft.euframe.message.config;

/**
 * 视频订阅准入 SPI。
 *
 * 当前版本：所有已发布视频对所有人开放，message 模块不依赖 content 模块的 Repository，
 * 没有默认实现时 ChannelInterceptor 一律放行 video topic。
 *
 * 后续接入付费视频时，由 content 模块（或新建 access 模块）提供一个 @Component 实现：
 *   - 校验资源 id 存在 / status=1
 *   - 校验当前 userId 是否已购买 / 是否在白名单
 *   - 拒绝时返回 false，interceptor 会丢弃该 SUBSCRIBE 帧
 *
 * 之所以走 SPI 而不是直接 import ResourceRepository：
 * 1) message 模块本来不依赖 content，反向依赖会引入循环；
 * 2) 鉴权策略未来可能做成插件化（章节解锁 / 会员策略 / 时间窗口），
 *    在此早做接口隔离。
 */
public interface VideoAccessGuard {

    /**
     * @param userId      当前订阅者的 userId，未登录时传 null
     * @param resourceId  视频资源 id
     * @return            true 放行，false 拒绝订阅
     */
    boolean canSubscribe(Long userId, Long resourceId);
}
