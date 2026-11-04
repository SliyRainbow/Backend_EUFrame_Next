package com.eypasoft.euframe.common.utils;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.regex.Pattern;

/**
 * 公开展示的图片地址只认本站能给出的两种形态：站内媒体资产 {@code /api/content/media-assets/{id}/content}
 * （所有上传都走同一条上传管线，存哪家存储由后台的存储位置决定，地址里不带存储商），以及 https 绝对地址
 * （老数据里的外站图片）。
 *
 * <p>其余一律拒绝：{@code javascript:} / {@code data:} 是注入载体，{@code http:} 在 https 站点上
 * 本来就显示不出来，带 {@code user:pass@} 的地址常用来伪装域名。站内媒体资产谁能看由内容端点逐次鉴权，
 * 填了别人的资产 id 也只会按查看者的权限显示或不显示。</p>
 *
 * <p>用到它的表在数据库里都有同构的 CHECK（如 {@code ck_product_evaluation_image_url}、
 * {@code ck_catalog_item_image_url}）兜住绕过应用层的写入；改这里要一起改那些约束。</p>
 */
public final class UploadedImageUrls {

    private static final Pattern SITE_MEDIA_ASSET = Pattern.compile("^/api/content/media-assets/[1-9][0-9]{0,17}/content$");

    private UploadedImageUrls() {
    }

    /** 地址是不是上面两种形态之一。调用方先去掉首尾空白。 */
    public static boolean isAcceptable(String url) {
        if (url == null || url.isEmpty()) return false;
        if (url.startsWith("/")) return SITE_MEDIA_ASSET.matcher(url).matches();
        // 前缀按字面比对（区分大小写）：数据库 CHECK 的正则也是区分大小写的，
        // 这里若放行 "HTTPS://"，同一个地址就会在落库时撞约束变成 500。
        if (!url.startsWith("https://")) return false;
        try {
            URI uri = new URI(url);
            return uri.getHost() != null
                    && uri.getRawUserInfo() == null
                    // 与数据库 CHECK 同口径：主机之后必须跟路径，裸域名不是一张图
                    && uri.getRawPath() != null && uri.getRawPath().startsWith("/");
        } catch (URISyntaxException malformed) {
            return false;
        }
    }
}
