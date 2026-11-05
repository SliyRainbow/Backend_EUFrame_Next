package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.common.model.UploadCategory;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.system.model.dto.SysConfigDTO;
import com.eypasoft.euframe.system.service.MailTestService;
import com.eypasoft.euframe.system.service.StorageLocationAdminService;
import com.eypasoft.euframe.system.service.SysConfigService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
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

import java.util.Arrays;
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
    private final StorageLocationAdminService storageLocations;
    private final MailTestService mailTest;

    public AdminSystemController(SysConfigService sysConfigService, StorageLocationAdminService storageLocations,
                                 MailTestService mailTest) {
        this.sysConfigService = sysConfigService;
        this.storageLocations = storageLocations;
        this.mailTest = mailTest;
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
        // The service merges patches while holding the configuration row lock.
        sysConfigService.saveConfig(request.configKey(), request.configName(), value, request.description());
        return Result.success(null);
    }

    /** 全局格式名单的分类清单，以及各媒体大小的缺省与上限；站内图片共用 IMAGE，不另设大小。 */
    @GetMapping("/upload-policy/catalog")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<List<UploadCategoryView>> uploadCategories() {
        return Result.success(Arrays.stream(UploadCategory.values()).filter(category -> category != UploadCategory.SITE_IMAGE)
                .map(UploadCategoryView::of).toList());
    }

    /** @param formats 可选的扩展名，缺省全部放行 */
    public record UploadCategoryView(String key, List<String> formats, long defaultMaxSizeMb, long ceilingMb) {
        static UploadCategoryView of(UploadCategory category) {
            return new UploadCategoryView(category.key(), category.defaultExtensions(),
                    category.defaultMaxBytes() / (1024 * 1024), category.ceilingMegabytes());
        }
    }

    @GetMapping("/storage/adapters")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<List<StorageLocationAdminService.AdapterView>> storageAdapters() {
        return Result.success(storageLocations.adapters());
    }

    /** 交付方式与各自要填的设置（媒体网关的域名、密钥编号与密钥）；适配器只列它能用哪几种 */
    @GetMapping("/storage/delivery-modes")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<List<StorageLocationAdminService.DeliveryModeView>> storageDeliveryModes() {
        return Result.success(storageLocations.deliveryModes());
    }

    @GetMapping("/storage/locations")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<List<StorageLocationAdminService.LocationView>> storageLocations() {
        return Result.success(storageLocations.listViews());
    }

    @PostMapping("/storage/locations")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<StorageLocationAdminService.LocationView> saveStorageLocation(
            @RequestBody StorageLocationAdminService.SaveLocation request) {
        return Result.success(storageLocations.save(request));
    }

    @PostMapping("/storage/locations/{code}/test")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Void> testStorageLocation(@PathVariable @Size(max = 64) String code) {
        storageLocations.testConnection(code);
        return Result.success(null, "存储连接测试成功");
    }

    /** 用已保存的邮件设置真的发一封；发不出去也返回 200，结果里说明卡在哪一步 */
    @PostMapping("/mail/test")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<MailTestService.Result> testMail(@Valid @RequestBody MailTestRequest request) {
        return Result.success(mailTest.sendTest(request.recipient()));
    }

    public record MailTestRequest(
            @NotBlank(message = "请填写收件地址") @Email(message = "收件地址格式不正确") @Size(max = 254) String recipient
    ) { }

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
