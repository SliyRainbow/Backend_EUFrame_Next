package com.eypasoft.euframe.discovery.search.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

/**
 * 热门搜索词视图项。
 *
 * @param term  展示与点击检索用的热词文本
 * @param tagId 关联规范标签 ID（来源于热门内容标签时非空，JSON 序列化为字符串避免前端大整数精度丢失）
 * @param count 当前查看者分级范围内关联的公开作品数
 * @param score 综合热度分（近期浏览热度优先，低流量时回退为公开作品互动与频次权重）
 */
public record TrendingTermView(
        String term,
        @JsonSerialize(using = ToStringSerializer.class) Long tagId,
        long count,
        double score
) {
}
