package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.application.query.ContentScope;
import com.eypasoft.euframe.content.application.query.ContentFeatures;
import com.eypasoft.euframe.content.application.query.TagStatistics;
import com.eypasoft.euframe.content.domain.model.ContentRating;

import java.util.Collection;
import java.util.Map;

/** 推荐引擎向内容模块要的作品特征与标签统计。只读，只涉及公开发布的作品。 */
public interface ContentFeatureQuery {

    /** 单次最多查询的作品数；超出部分不查。 */
    int MAX_IDS = 1000;

    /** 这些作品里查看者看得到的那几部的特征，按作品 id 索引；看不到的不在结果里。 */
    Map<Long, ContentFeatures> features(Collection<Long> articleIds, ContentRating viewerRating);

    /** 在给定分区与有效子分类内读取可见作品特征。 */
    Map<Long, ContentFeatures> features(Collection<Long> articleIds, ContentRating viewerRating, ContentScope scope);

    /** 全站公开作品的标签文档频率（不分分级：它是基准分布，不向谁展示任何作品）。 */
    TagStatistics tagStatistics();

    /**
     * 这些作品里查看者拿着链接能打开的那几部的标题，去掉方括号标注（老站标题前的日期、平台、分组），
     * 只剩标注时用原标题；按作品 id 索引。推荐理由要提到它们（「看过《某某》的人也在看」，
     * 某某是他自己看过、赞过的作品），一句话里放不下整串标注。
     */
    Map<Long, String> bareTitles(Collection<Long> articleIds, ContentRating viewerRating);
}
