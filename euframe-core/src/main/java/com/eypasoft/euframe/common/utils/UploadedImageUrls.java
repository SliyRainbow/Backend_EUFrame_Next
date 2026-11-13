package com.eypasoft.euframe.common.utils;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.regex.Pattern;

/**
 * 校验公开图片地址，支持站内媒体资产路径及符合约束的 HTTPS 绝对地址。
 *
 * <p>拒绝脚本、数据和协议相对地址，以及用户信息、控制字符等不安全结构。
 * 站内资产仍由内容端点按当前查看者鉴权；规则变更须同步相关数据库 CHECK 约束。</p>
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
