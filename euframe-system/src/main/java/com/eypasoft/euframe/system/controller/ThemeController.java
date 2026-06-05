package com.eypasoft.euframe.system.controller;

import com.eypasoft.euframe.system.model.vo.ThemeVo;
import com.eypasoft.euframe.system.service.ThemeService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/themes")
public class ThemeController {

    @Autowired
    private ThemeService themeService;

    /**
     * 精准获取当前登录用户的昵称
     * 避免直接调用 toString() 导致敏感信息泄露
     */
    private String getCurrentUserNickname() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated() || "anonymousUser".equals(authentication.getPrincipal())) {
            return null;
        }

        Object principal = authentication.getPrincipal();

        try {
            Method getNickname = principal.getClass().getMethod("getNickname");
            Object nickname = getNickname.invoke(principal);
            if (nickname != null && !nickname.toString().isEmpty()) {
                return nickname.toString();
            }
        } catch (Exception e) {
        }

        try {
            Method getUsername = principal.getClass().getMethod("getUsername");
            Object username = getUsername.invoke(principal);
            if (username != null && !username.toString().isEmpty()) {
                return username.toString();
            }
        } catch (Exception e) {

        }

        String name = authentication.getName();
        if (name.length() > 64) {
            return name.substring(0, 64);
        }
        return name;
    }

    @PostMapping("/save")
    public Map<String, Object> save(@RequestBody ThemeVo themeVo) {
        String authorName = getCurrentUserNickname();
        if (authorName == null) {
            return result(401, "请先登录", null);
        }

        if (themeVo.getId() == null || themeVo.getId().isEmpty()) {
            themeVo.setAuthor(authorName);
        } else {
            ThemeVo existing = themeService.getThemeById(themeVo.getId());
            if (existing != null && !authorName.equals(existing.getAuthor())) {
                return result(403, "无权修改他人的主题", null);
            }
            themeVo.setAuthor(authorName);
        }

        themeService.saveTheme(themeVo);
        return result(200, "保存成功", null);
    }

    @GetMapping("/my")
    public Map<String, Object> myThemes() {
        String authorName = getCurrentUserNickname();
        if (authorName == null) return result(401, "请先登录", null);

        return result(200, "success", themeService.getMyThemes(authorName));
    }

    @GetMapping("/market")
    public Map<String, Object> market() {
        String authorName = getCurrentUserNickname();
        // 市场列表：显示所有公开的，且不是我自己的
        return result(200, "success", themeService.getMarketThemes(authorName));
    }

    @GetMapping("/{id}")
    public Map<String, Object> detail(@PathVariable String id) {
        return result(200, "success", themeService.getThemeById(id));
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@PathVariable String id) {
        String authorName = getCurrentUserNickname();
        if (authorName == null) return result(401, "请先登录", null);

        ThemeVo existing = themeService.getThemeById(id);
        if (existing == null) return result(404, "主题不存在", null);

        // 只能删除自己的主题
        if (!authorName.equals(existing.getAuthor())) {
            return result(403, "无权删除他人的主题", null);
        }

        themeService.deleteTheme(id);
        return result(200, "删除成功", null);
    }

    private Map<String, Object> result(int code, String msg, Object data) {
        Map<String, Object> map = new HashMap<>();
        map.put("code", code);
        map.put("message", msg);
        map.put("data", data);
        return map;
    }
}
