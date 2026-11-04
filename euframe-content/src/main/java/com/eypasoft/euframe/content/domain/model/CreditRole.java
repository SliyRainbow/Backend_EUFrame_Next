package com.eypasoft.euframe.content.domain.model;

/**
 * 作品署名角色。
 *
 * <p>品类共用角色词表，具体署名通过文章、曲目、歌词或字幕的有外键关系保存。
 * 署名描述内容贡献，不授予站内账号权限；原始 artist 字段不足以推断 PERFORMER。</p>
 *
 * <p>取值必须与四类 credit 表的 CHECK 约束
 * 逐个对应，由 {@code CreditRoleContractTest} 双向守住。新增角色要同时加枚举和迁移，
 * 不要只改一边。</p>
 */
public enum CreditRole {
    /** 作者：文学作品的写作者。 */
    AUTHOR,
    /** 画师：图集、封面的绘制者。 */
    ILLUSTRATOR,
    /** 作曲。 */
    COMPOSER,
    /** 编曲。 */
    ARRANGER,
    /** 演唱或演奏。 */
    PERFORMER,
    /** 作词。 */
    LYRICIST,
    /** 翻译：歌词、文学、字幕的译者，含汉化组。 */
    TRANSLATOR,
    /** 配音。 */
    VOICE_ACTOR,
    /** 开发者：游戏的制作方。 */
    DEVELOPER,
    /** 发行或社团。 */
    PUBLISHER,
    /** 字幕制作：时轴、压制等非翻译的字幕工序。 */
    SUBTITLER,
    /** 其它，配合 credit 的 note 说明具体工种（如嵌字、监修）。 */
    OTHER
}
