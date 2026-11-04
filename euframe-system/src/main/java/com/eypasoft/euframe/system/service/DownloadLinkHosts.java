package com.eypasoft.euframe.system.service;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 网盘链接的域名白名单（download_policy.linkHosts）：管理员填一段文本，每行（或逗号、空格分隔）一个域名。
 *
 * <p>条目放行自身及其子域名，所以写 {@code alipan.com} 即可覆盖 {@code www.alipan.com}。
 * 留空表示用默认列表——白名单被误清空时不至于让所有网盘链接都存不了。
 * 写入时（{@link SysConfigService}）逐条校验，读取时（{@link RuntimeSettingsProviderImpl}）按同一规则解析。</p>
 */
final class DownloadLinkHosts {

    /** 常见国内网盘，加上游戏常用的发布站（开发库老游戏正文里出现过的） */
    static final List<String> DEFAULTS = List.of(
            "pan.baidu.com", "yun.baidu.com", "alipan.com", "aliyundrive.com", "pan.quark.cn",
            "123pan.com", "123pan.cn", "123684.com", "123865.com", "123912.com",
            "lanzoux.com", "lanzoui.com", "lanzouw.com", "lanzouo.com", "lanzoul.com", "lanzouq.com",
            "cloud.189.cn", "pan.xunlei.com", "drive.uc.cn", "caiyun.139.com", "yun.139.com", "share.weiyun.com",
            "drive.google.com", "onedrive.live.com", "1drv.ms", "sharepoint.com", "dropbox.com", "mega.nz",
            "github.com", "itch.io", "gamejolt.com", "modrinth.com", "gamebanana.com", "store.steampowered.com"
    );

    static final int MAX_ENTRIES = 200;

    private static final Pattern SEPARATOR = Pattern.compile("[\\s,，;；]+");
    private static final Pattern HOST = Pattern.compile(
            "(?=.{1,253}$)[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+");

    private DownloadLinkHosts() {
    }

    /**
     * @throws IllegalArgumentException 有条目不是合法域名时，消息里带上那一条
     */
    static List<String> parse(String text) {
        if (text == null || text.isBlank()) return DEFAULTS;
        Set<String> hosts = new LinkedHashSet<>();
        for (String raw : SEPARATOR.split(text.trim())) {
            String host = normalize(raw);
            if (host.isEmpty()) continue;
            if (!HOST.matcher(host).matches()) throw new IllegalArgumentException(raw);
            hosts.add(host);
        }
        if (hosts.size() > MAX_ENTRIES) throw new IllegalArgumentException("最多 " + MAX_ENTRIES + " 个域名");
        return hosts.isEmpty() ? DEFAULTS : List.copyOf(hosts);
    }

    /** 容忍管理员顺手粘贴的协议头、通配前缀与末尾斜杠 */
    private static String normalize(String raw) {
        String host = raw.trim().toLowerCase(Locale.ROOT);
        for (String prefix : Arrays.asList("https://", "http://", "*.")) {
            if (host.startsWith(prefix)) host = host.substring(prefix.length());
        }
        while (host.endsWith("/") || host.endsWith(".")) host = host.substring(0, host.length() - 1);
        return host;
    }
}
