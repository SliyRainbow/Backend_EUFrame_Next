package com.eypasoft.euframe.content.adapter.out.persistence;

import java.util.List;

/**
 * 作品公开全文检索投影文档。
 *
 * <p>仅包含脱敏后的公开可见文本与过滤/排序元数据（绝不包含隐藏块或易变头像封面地址）；
 * 展示层卡片字段统一在召回主键后由关系型查询实时回填。定义在持久化投影包内以保持单向包依赖。</p>
 *
 * @param docId              索引唯一文档主键（主文档为 {@code a_<articleId>}，超长小说续块为 {@code a_<articleId>_<chunk>}）
 * @param articleId          业务作品 ID（配置为 {@code distinctAttribute} 实现多块小说按作品去重）
 * @param title              作品标题（最高相关性检索权重）
 * @param tags               作品规范标签及关联别名词表（次高相关性检索权重）
 * @param credits            作者昵称、制作人员署名、曲师/专辑、游戏引擎/开发商等创作者元数据
 * @param summary            作品简介
 * @param bodyText           净化后的公开正文或章节文本切片
 * @param articleType        作品分区类型
 * @param contentRating      内容分级
 * @param tagIds             作品挂载的规范标签 ID 列表
 * @param likeCount          点赞数
 * @param publishedAtEpochMs 发布时间毫秒时间戳
 */
public record SearchIndexArticleProjection(
        String docId,
        long articleId,
        String title,
        List<String> tags,
        List<String> credits,
        String summary,
        String bodyText,
        String articleType,
        String contentRating,
        List<Long> tagIds,
        long likeCount,
        long publishedAtEpochMs
) {
    public static final int MAX_CHUNKS_PER_ARTICLE = 8;

    public static List<String> allPossibleDocIds(long articleId) {
        String base = "a_" + articleId;
        return List.of(
                base,
                base + "_1",
                base + "_2",
                base + "_3",
                base + "_4",
                base + "_5",
                base + "_6",
                base + "_7"
        );
    }
}
