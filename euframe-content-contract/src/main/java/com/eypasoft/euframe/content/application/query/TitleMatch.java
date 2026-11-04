package com.eypasoft.euframe.content.application.query;

/**
 * 标题相近的一对作品：种子是他互动过的（或详情页正在看的）那部，articleId 是标题与它相近的另一部。
 *
 * @param similarity 字符三元组相似度（0~1，去掉标题里的方括号标注之后比）
 */
public record TitleMatch(long seedArticleId, long articleId, double similarity) { }
