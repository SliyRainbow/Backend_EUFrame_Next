package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 投稿写入的通用输入规则。作品本身与各品类的内容校验器共用，同一条规则只写一处，报错口径一致。
 */
final class ContentInputRules {

    private static final Pattern LANGUAGE_TAG = Pattern.compile("[A-Za-z]{2,8}(?:-[A-Za-z0-9]{1,8})*");

    private ContentInputRules() {
    }

    static String requiredText(String value, String field, int maxLength) {
        String normalized = optionalText(value, maxLength);
        if (normalized == null) throw new BusinessException(field + "不能为空");
        return normalized;
    }

    static String optionalText(String value, int maxLength) {
        if (value == null) return null;
        String normalized = value.trim();
        if (normalized.isEmpty()) return null;
        if (normalized.length() > maxLength) throw new BusinessException("文本长度超过 " + maxLength + " 字");
        return normalized;
    }

    static void requireLanguageTag(String languageTag) {
        if (languageTag == null || !LANGUAGE_TAG.matcher(languageTag).matches()) {
            throw new BusinessException("语言标签格式不正确");
        }
    }

    static void ensureUnique(List<?> values, String field) {
        if (values.stream().distinct().count() != values.size()) throw new BusinessException(field + "不能重复");
    }

    static void ensureUniqueIds(List<Long> ids, String field) {
        List<Long> nonNull = ids.stream().filter(Objects::nonNull).toList();
        if (nonNull.stream().distinct().count() != nonNull.size()) throw new BusinessException(field + "不能重复");
    }

    /** 字幕、歌词这类挂在子项下的记录：只有父子项本身是已有记录时，才允许沿用已有 id。 */
    static void validateAttachmentId(Long id, boolean existingParent, String field) {
        if (id != null && (id <= 0 || !existingParent)) {
            throw new BusinessException(field + " ID 无效；新建子项不能引用已有记录");
        }
    }
}
