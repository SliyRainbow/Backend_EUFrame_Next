package com.eypasoft.euframe.content.domain.model;

/**
 * 一次上传拿来做什么：决定按哪一类上传规则收，以及存好的资产谁能看。所有文件都走同一条上传管线、
 * 存进后台配置的存储位置、经同一个内容端点鉴权交付；用途只改变这两件事。
 */
public enum UploadPurpose {
    /** 作品素材（封面、视频、图集……）：按各自类型的上传规则；作品发布后按作品状态与分级可见。 */
    WORK,
    /**
     * 公开展示的站内小图（头像、横幅、帖子与评论配图、商品评价图、店铺头像、装扮图）：按「站内小图」规则，
     * 存好即是公开素材，谁都能看——仍只经站内地址交付，不给直链。
     */
    PUBLIC_IMAGE,
    /** 只给自己看的站内小图（主题背景、主题横幅）：按「站内小图」规则，只有上传者能看。 */
    PRIVATE_IMAGE;

    /** 按「站内小图」规则收：只收图片，格式、大小与尺寸都比作品素材严。 */
    public boolean siteImage() {
        return this != WORK;
    }

    /** 存好即是公开素材（{@code media_asset.publicly_readable}）。 */
    public boolean publiclyReadable() {
        return this == PUBLIC_IMAGE;
    }
}
