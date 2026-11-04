package com.eypasoft.euframe.commerce.evaluation.application;

/**
 * 评价作者的展示信息。
 *
 * @param avatar 头像地址；未设置时为 null，由展示层兜底
 */
public record EvaluationAuthor(long userId, String displayName, String avatar) {
}
