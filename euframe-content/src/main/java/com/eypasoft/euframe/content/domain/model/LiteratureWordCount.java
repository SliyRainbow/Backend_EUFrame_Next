package com.eypasoft.euframe.content.domain.model;

/**
 * 小说的字数口径：正文纯文本里的非空白字符数——中文按字、英文按字母计。
 *
 * <p>与老站的统计一致（开发库 165 篇老作品按这个口径多数只差个位数，差异来自老站正文里后来清掉的短代码），
 * 作品上的阅读时长（500 字/分钟）也按它汇总。按码点计数，一个表情符号算一个字。</p>
 */
public final class LiteratureWordCount {

    private LiteratureWordCount() {
    }

    public static int of(String plainText) {
        if (plainText == null || plainText.isEmpty()) return 0;
        return (int) plainText.codePoints()
                .filter(codePoint -> !Character.isWhitespace(codePoint) && !Character.isSpaceChar(codePoint))
                .count();
    }
}
