package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.common.model.UploadCategory;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.system.application.port.in.ManageStorageLocationsUseCase;
import com.eypasoft.euframe.system.application.port.in.ManageSystemConfigUseCase;
import com.eypasoft.euframe.system.application.port.in.SendMailTestUseCase;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/admin/system")
@PreAuthorize("hasRole('EDITOR')")
@Validated
public class AdminSystemController {
    private static final Set<String> EDITOR_CONFIG_KEYS = Set.of("announcement");
    private static final Set<String> EDITOR_ANNOUNCEMENT_FIELDS = Set.of(
            "announcementEnabled", "announcementText", "announcementLevel"
    );

    private final ManageSystemConfigUseCase sysConfigService;
    private final ManageStorageLocationsUseCase storageLocations;
    private final SendMailTestUseCase mailTest;

    public AdminSystemController(
            ManageSystemConfigUseCase sysConfigService,
            ManageStorageLocationsUseCase storageLocations,
            SendMailTestUseCase mailTest
    ) {
        this.sysConfigService = sysConfigService;
        this.storageLocations = storageLocations;
        this.mailTest = mailTest;
    }

    @GetMapping(value = "/configs", produces = "application/json")
    public ApiData<List<ManageSystemConfigUseCase.View>> listConfigs(Authentication authentication) {
        List<ManageSystemConfigUseCase.View> configs = sysConfigService.listMaskedConfigs();
        if (isAdministrator(authentication)) return new ApiData<>(configs);
        return new ApiData<>(configs.stream()
                .filter(view -> EDITOR_CONFIG_KEYS.contains(view.configKey()))
                .map(this::filterEditorFields)
                .toList());
    }

    @GetMapping(value = "/config/{key}", produces = "application/json")
    public ApiData<ManageSystemConfigUseCase.View> getConfig(
            @PathVariable @Size(max = 64) String key, Authentication authentication) {
        assertCanAccessConfig(authentication, key);
        ManageSystemConfigUseCase.View view = sysConfigService.getMaskedConfig(key);
        return new ApiData<>(isAdministrator(authentication) || view == null ? view : filterEditorFields(view));
    }

    @PostMapping("/config")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void saveConfig(
            @Valid @RequestBody SaveRequest request, Authentication authentication) {
        assertCanAccessConfig(authentication, request.configKey());
        Map<String, Object> value = request.configValue();
        if (!isAdministrator(authentication) && !EDITOR_ANNOUNCEMENT_FIELDS.containsAll(value.keySet())) {
            throw new AccessDeniedException("当前审核员无权修改该配置字段");
        }
        if (authentication != null && authentication.getPrincipal() instanceof AuthenticatedUser operator
                && operator.getId() != null && operator.getId() > 0) {
            sysConfigService.saveConfig(request.configKey(), request.configName(), value, request.description(), operator.getId());
        } else {
            sysConfigService.saveConfig(request.configKey(), request.configName(), value, request.description());
        }
    }

    public record SaveRequest(
            @NotBlank @Size(max = 64) String configKey,
            @Size(max = 100) String configName,
            @NotNull @Size(max = 100) Map<String, Object> configValue,
            @Size(max = 500) String description
    ) { }

    /** 全局格式名单的分类清单，以及各媒体大小的缺省与上限；站内图片共用 IMAGE，不另设大小。 */
    @GetMapping(value = "/uploads/policy/catalog", produces = "application/json")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiData<List<UploadCategoryView>> uploadCategories() {
        return new ApiData<>(Arrays.stream(UploadCategory.values()).filter(category -> category != UploadCategory.SITE_IMAGE)
                .map(UploadCategoryView::of).toList());
    }

    /** @param formats 可选的扩展名，缺省全部放行 */
    public record UploadCategoryView(String key, List<String> formats, long defaultMaxSizeMb, long ceilingMb) {
        static UploadCategoryView of(UploadCategory category) {
            return new UploadCategoryView(category.key(), category.defaultExtensions(),
                    category.defaultMaxBytes() / (1024 * 1024), category.ceilingMegabytes());
        }
    }

    @GetMapping(value = "/storage/adapters", produces = "application/json")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiData<List<ManageStorageLocationsUseCase.AdapterView>> storageAdapters() {
        return new ApiData<>(storageLocations.adapters());
    }

    /** 交付方式与各自要填的设置（媒体网关的域名、密钥编号与密钥）；适配器只列它能用哪几种 */
    @GetMapping(value = "/storage/delivery", produces = "application/json")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiData<List<ManageStorageLocationsUseCase.DeliveryModeView>> storageDeliveryModes() {
        return new ApiData<>(storageLocations.deliveryModes());
    }

    @GetMapping(value = "/storage/locations", produces = "application/json")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiData<List<ManageStorageLocationsUseCase.LocationView>> storageLocations() {
        return new ApiData<>(storageLocations.listViews());
    }

    @PostMapping(value = "/storage/locations", produces = "application/json")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiData<ManageStorageLocationsUseCase.LocationView> saveStorageLocation(
            @Valid @RequestBody ManageStorageLocationsUseCase.SaveLocation request) {
        return new ApiData<>(storageLocations.save(request));
    }

    @PostMapping("/storage/locations/{code}/test")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void testStorageLocation(@PathVariable @Size(max = 64) String code) {
        storageLocations.testConnection(code);
    }

    /** 用已保存的邮件设置真的发一封；发不出去也返回 200，结果里说明卡在哪一步 */
    @PostMapping(value = "/mail/test", produces = "application/json")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiData<SendMailTestUseCase.Result> testMail(@Valid @RequestBody MailTestRequest request) {
        return new ApiData<>(mailTest.sendTest(request.recipient()));
    }

    public record MailTestRequest(
            @NotBlank(message = "请填写收件地址") @Email(message = "收件地址格式不正确") @Size(max = 254) String recipient
    ) { }

    private void assertCanAccessConfig(Authentication authentication, String key) {
        if (!isAdministrator(authentication) && !EDITOR_CONFIG_KEYS.contains(key)) {
            throw new AccessDeniedException("当前审核员无权访问该配置");
        }
    }

    private ManageSystemConfigUseCase.View filterEditorFields(ManageSystemConfigUseCase.View view) {
        Map<String, Object> visible = new LinkedHashMap<>();
        if (view.configValue() != null) {
            view.configValue().forEach((key, value) -> {
                if (EDITOR_ANNOUNCEMENT_FIELDS.contains(key)) visible.put(key, value);
            });
        }
        return new ManageSystemConfigUseCase.View(view.configKey(), view.configName(), visible, view.description());
    }

    private boolean isAdministrator(Authentication authentication) {
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()));
    }
}
