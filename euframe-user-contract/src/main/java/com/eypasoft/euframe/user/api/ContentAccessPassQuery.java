package com.eypasoft.euframe.user.api;

import java.util.Optional;

/**
 * 内容分级通行证的热路径查询契约。
 *
 * <p>内容模块在每次 feed / 搜索 / 详情 / 媒体字节请求里解析查看者的有效分级，
 * 这个接口就是那次解析要打的唯一一次身份侧查询（单行索引查找）。
 * 管理操作在 {@link ContentAccessPassAdministration}，两者分开是为了让
 * 热路径契约保持最小。</p>
 */
public interface ContentAccessPassQuery {

    /**
     * 返回用户当前有效通行证的最高分级（{@code TEEN} / {@code MATURE} / {@code ADULT}）。
     * 无通行证、已撤销或已到期时返回空。值以字符串透传，由内容模块解析为其分级枚举——
     * user 模块不依赖 content-contract。
     */
    Optional<String> activeMaxRating(long userId);
}
