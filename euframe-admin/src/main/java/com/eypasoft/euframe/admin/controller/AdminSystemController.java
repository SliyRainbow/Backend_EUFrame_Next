package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.system.model.dto.SysConfigDTO;
import com.eypasoft.euframe.system.service.StorageLocationService;
import com.eypasoft.euframe.system.service.SysConfigService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/admin/system")
@PreAuthorize("hasRole('EDITOR')")
@Validated
public class AdminSystemController {
    private static final Set<String> EDITOR_CONFIG_KEYS = Set.of("announcement");
    private static final Set<String> EDITOR_ANNOUNCEMENT_FIELDS = Set.of(
            "announcementEnabled", "announcementText", "announcementLevel"
    );

    private final SysConfigService sysConfigService;
    private final StorageLocationService storageLocations;

    public AdminSystemController(SysConfigService sysConfigService, StorageLocationService storageLocations) {
        this.sysConfigService = sysConfigService;
        this.storageLocations = storageLocations;
    }

    @GetMapping("/configs")
    public Result<List<SysConfigDTO.View>> listConfigs(Authentication authentication) {
        List<SysConfigDTO.View> configs = sysConfigService.listMaskedConfigs();
        if (isAdministrator(authentication)) return Result.success(configs);
        return Result.success(configs.stream()
                .filter(view -> EDITOR_CONFIG_KEYS.contains(view.configKey()))
                .map(this::filterEditorFields)
                .toList());
    }

    @GetMapping("/config/{key}")
    public Result<SysConfigDTO.View> getConfig(
            @PathVariable @Size(max = 64) String key, Authentication authentication) {
        assertCanAccessConfig(authentication, key);
        SysConfigDTO.View view = sysConfigService.getMaskedConfig(key);
        return Result.success(isAdministrator(authentication) || view == null ? view : filterEditorFields(view));
    }

    @PostMapping("/config")
    public Result<Void> saveConfig(
            @Valid @RequestBody SysConfigDTO.SaveRequest request, Authentication authentication) {
        assertCanAccessConfig(authentication, request.configKey());
        Map<String, Object> value = request.configValue();
        if (!isAdministrator(authentication)) {
            if (!EDITOR_ANNOUNCEMENT_FIELDS.containsAll(value.keySet())) {
                throw new AccessDeniedException("当前审核员无权修改该配置字段");
            }
        }
        if ("announcement".equals(request.configKey())) {
            // 公告与维护模式共用一条配置记录。两个页面都只提交自己的字段，
            // 因此无论管理员还是审核员，都必须由服务端合并补丁以保留另一视图的数据。
            Map<String, Object> merged = new LinkedHashMap<>(sysConfigService.getConfig(request.configKey()));
            merged.putAll(value);
            value = merged;
        }
        sysConfigService.saveConfig(request.configKey(), request.configName(), value, request.description());
        return Result.success(null);
    }

    @GetMapping("/storage/adapters")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<List<com.eypasoft.euframe.objectstorage.StorageAdapterDescriptor>> storageAdapters() {
        return Result.success(storageLocations.adapters());
    }

    @GetMapping("/storage/locations")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<List<StorageLocationService.LocationView>> storageLocations() {
        return Result.success(storageLocations.listViews());
    }

    @PostMapping("/storage/locations")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<StorageLocationService.LocationView> saveStorageLocation(
            @RequestBody StorageLocationService.SaveLocation request) {
        return Result.success(storageLocations.save(request));
    }

    @PostMapping("/storage/locations/{code}/test")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Void> testStorageLocation(@PathVariable @Size(max = 64) String code) {
        storageLocations.testConnection(code, null);
        return Result.success(null, "存储连接测试成功");
    }

    private void assertCanAccessConfig(Authentication authentication, String key) {
        if (!isAdministrator(authentication) && !EDITOR_CONFIG_KEYS.contains(key)) {
            throw new AccessDeniedException("当前审核员无权访问该配置");
        }
    }

    private SysConfigDTO.View filterEditorFields(SysConfigDTO.View view) {
        Map<String, Object> visible = new LinkedHashMap<>();
        if (view.configValue() != null) {
            view.configValue().forEach((key, value) -> {
                if (EDITOR_ANNOUNCEMENT_FIELDS.contains(key)) visible.put(key, value);
            });
        }
        return new SysConfigDTO.View(view.configKey(), view.configName(), visible, view.description());
    }

    private boolean isAdministrator(Authentication authentication) {
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()));
    }
}
