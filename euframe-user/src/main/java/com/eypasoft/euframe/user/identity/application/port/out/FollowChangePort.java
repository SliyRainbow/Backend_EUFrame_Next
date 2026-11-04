package com.eypasoft.euframe.user.identity.application.port.out;

/**
 * 他关注的人变了。关注是推荐的输入（关注的人近期发布的作品）：推荐据此作废他暂存的结果，下次翻页按新的排。
 *
 * <p>用户模块不依赖推荐模块，桥接实现放在组合根（euframe-server）。实现方要等事务提交之后才生效，
 * 并自己吞掉异常——关注的主流程不该因为它失败。</p>
 */
public interface FollowChangePort {

    void followingChanged(long followerId);
}
