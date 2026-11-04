package com.eypasoft.euframe.recommendation.interest.application.query;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

/**
 * 兴趣引导里的一个选项：一个标签。
 *
 * @param tagId 规范标签的 id（选项所用的标签后来被并成了同义词的，这里给的是它并入的那个）
 */
public record InterestOptionView(@JsonSerialize(using = ToStringSerializer.class) long tagId, String name) { }
