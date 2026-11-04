package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.content.application.port.out.RichTextSanitizerPort;

/**
 * 各品类内容校验器的共同输入。
 *
 * @param submission            是否为提交（提交比草稿多一条「至少要有一项内容」）
 * @param allowExistingChildIds 编辑时允许沿用已有子项 id，创建时不允许
 * @param assets                本次写入引用的媒体资产
 * @param bodyImages            作品正文里的图片（有的品类不允许正文插图）
 */
record ContentPreparation(
        boolean submission,
        boolean allowExistingChildIds,
        ReferencedAssets assets,
        RichTextSanitizerPort.EmbeddedImages bodyImages
) {
}
