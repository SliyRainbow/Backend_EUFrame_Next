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

    /** 限制最多 18 位十进制正整数，确保纯正则匹配即可保证不越出 PostgreSQL bigint 上界。 */
    private static final Pattern SITE_MEDIA_ASSET = Pattern.compile("^/api/v1/media/[1-9][0-9]{0,17}/content$");

    private UploadedImageUrls() {
    }

    /** 校验图片地址是否为合法站内媒体路径或受控 HTTPS 绝对地址（调用方需先去除首尾空白）。 */
    public static boolean isAcceptable(String url) {
        if (url == null || url.isEmpty()) return false;
        if (url.startsWith("/")) return SITE_MEDIA_ASSET.matcher(url).matches();
        // 前缀按字面区分大小写比对，与数据库 CHECK 约束保持一致。
        if (!url.startsWith("https://")) return false;
        try {
            URI uri = new URI(url);
            return uri.getHost() != null
                    && uri.getRawUserInfo() == null
                    && uri.getRawPath() != null && uri.getRawPath().startsWith("/");
        } catch (URISyntaxException malformed) {
            return false;
        }
    }
}
