package com.eypasoft.euframe.recommendation.privacy.domain;

/**
 * 用户对推荐的两项隐私开关。
 *
 * @param historyEnabled      是否记录新的浏览历史（关掉不删已有的，清空是另一个动作）
 * @param personalizedEnabled 是否个性化推荐；关掉后「推荐」与游客看到的热度排序相同，不用他的任何个人数据
 */
public record PrivacySetting(boolean historyEnabled, boolean personalizedEnabled) {

    /** 没保存过设置的人取默认值：两项都开。 */
    public static final PrivacySetting DEFAULT = new PrivacySetting(true, true);
}
