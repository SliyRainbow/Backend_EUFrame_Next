package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.forum.application.port.out.ForumTagPersistencePort;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 论坛帖子话题/标签解析与封面图片地址校验共享辅助类。
 */
final class ForumTopicNormalizer {

    static final int MAX_TAGS = 5;

    private ForumTopicNormalizer() {
    }

    /** 话题至多一个、标签至多五个；名称去空白、去重、限长 24。 */
    static List<Long> resolveLabels(ForumTagPersistencePort tags, long actorId,
                                    String topicName, List<String> tagNames) {
        List<ForumTagPersistencePort.LabelInput> labels = new ArrayList<>();
        String topic = normalizeLabelName(topicName);
        if (topic != null) {
            labels.add(new ForumTagPersistencePort.LabelInput("TOPIC", topic));
        }
        Set<String> uniqueTags = new LinkedHashSet<>();
        if (tagNames != null) {
            for (String raw : tagNames) {
                String name = normalizeLabelName(raw);
                if (name != null) uniqueTags.add(name);
            }
        }
        if (uniqueTags.size() > MAX_TAGS) {
            throw new BusinessException(400, "标签最多 " + MAX_TAGS + " 个");
        }
        for (String name : uniqueTags) {
            labels.add(new ForumTagPersistencePort.LabelInput("TAG", name));
        }
        if (labels.isEmpty()) {
            return List.of();
        }
        return tags.upsertBatch(labels, actorId);
    }

    static String normalizeLabelName(String name) {
        if (name == null) return null;
        String normalized = name.trim();
        while (normalized.startsWith("#")) {
            normalized = normalized.substring(1).trim();
        }
        if (normalized.isEmpty()) return null;
        for (int i = 0; i < normalized.length(); i++) {
            if (Character.isISOControl(normalized.charAt(i))) {
                throw new BusinessException(400, "话题/标签包含无效控制字符");
            }
        }
        if (normalized.length() > 24) {
            throw new BusinessException(400, "话题/标签不能超过 24 字");
        }
        return normalized;
    }

    static String normalizeCover(String coverImage) {
        if (coverImage == null || coverImage.isBlank()) return "";
        String url = coverImage.trim();
        boolean validScheme = url.startsWith("https://")
                || url.startsWith("http://")
                || (url.startsWith("/") && !url.startsWith("//") && !url.contains("\\"));
        if (url.length() > 512 || !validScheme) {
            throw new BusinessException(400, "封面图片地址无效");
        }
        return url;
    }
}
