package com.eypasoft.euframe.engagement.collection.application.port.out;

/**
 * 他的收藏变了。收藏是推荐的输入：推荐据此作废他暂存的结果，下次翻页按新的排。
 *
 * <p>collection 模块不依赖推荐模块，桥接实现放在组合根（euframe-server）。实现方要等事务提交之后才生效，
 * 并自己吞掉异常——收藏的主流程不该因为它失败。</p>
 */
public interface CollectionChangePort {

    void collectionChanged(long ownerId);
}
