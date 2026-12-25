package com.eypasoft.euframe.engagement.interaction.application.port.out;

/**
 * 他的点赞、评论变了。它们是推荐的输入：推荐据此作废他暂存的结果，下次翻页按新的排。
 *
 * <p>interaction 模块不依赖推荐模块，桥接实现放在组合根（euframe-server）。实现方要等事务提交之后才生效，
 * 并自己吞掉异常——点赞、评论的主流程不该因为它失败。</p>
 */
public interface EngagementChangePort {

    void engagementChanged(long userId);
}
