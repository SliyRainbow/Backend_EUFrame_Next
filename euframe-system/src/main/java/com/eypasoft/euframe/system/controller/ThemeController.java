package com.eypasoft.euframe.system.controller;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.system.model.vo.ThemeVo;
import com.eypasoft.euframe.system.service.ThemeService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/themes")
@Validated
public class ThemeController {

    private final ThemeService themeService;

    public ThemeController(ThemeService themeService) {
        this.themeService = themeService;
    }

    @PostMapping("/save")
    public Result<Void> save(@Valid @RequestBody ThemeVo themeVo) {
        AuthenticatedUser user = currentUserRequired();
        themeService.saveTheme(themeVo, user.getId(), displayName(user));
        return Result.success(null, "保存成功");
    }

    @GetMapping("/my")
    public Result<List<ThemeVo>> myThemes() {
        AuthenticatedUser user = currentUserRequired();
        return Result.success(themeService.getMyThemes(user.getId()));
    }

    @GetMapping("/market")
    public Result<List<ThemeVo>> market() {
        AuthenticatedUser user = currentUser();
        return Result.success(themeService.getMarketThemes(user != null ? user.getId() : null));
    }

    @GetMapping("/{id}")
    public Result<ThemeVo> detail(@PathVariable @Size(max = 64) String id) {
        AuthenticatedUser user = currentUser();
        ThemeVo theme = themeService.getThemeForViewer(id, user != null ? user.getId() : null);
        if (theme == null) {
            throw new BusinessException(404, "主题不存在");
        }
        return Result.success(theme);
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable @Size(max = 64) String id) {
        AuthenticatedUser user = currentUserRequired();
        themeService.deleteTheme(id, user.getId());
        return Result.success(null, "删除成功");
    }

    private AuthenticatedUser currentUser() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) return null;
        return authentication.getPrincipal() instanceof AuthenticatedUser user ? user : null;
    }

    private AuthenticatedUser currentUserRequired() {
        AuthenticatedUser user = currentUser();
        if (user == null) throw new BusinessException(401, "请先登录");
        return user;
    }

    private String displayName(AuthenticatedUser user) {
        if (user.getNickname() != null && !user.getNickname().isBlank()) return user.getNickname();
        if (user.getUsername() != null && !user.getUsername().isBlank()) return user.getUsername();
        return "用户" + user.getId();
    }
}
