package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.system.model.dto.SysConfigDTO;
import com.eypasoft.euframe.system.service.MailTestService;
import com.eypasoft.euframe.system.service.StorageLocationAdminService;
import com.eypasoft.euframe.system.service.SysConfigService;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AdminSystemControllerTest {

    private final SysConfigService configs = mock(SysConfigService.class);
    private final AdminSystemController controller = new AdminSystemController(
            configs, mock(StorageLocationAdminService.class), mock(MailTestService.class));

    @Test
    void editorOnlyReceivesAnnouncementConfiguration() {
        when(configs.listMaskedConfigs()).thenReturn(List.of(
                view("site_basic", Map.of("siteName", "EUFrame")),
                view("mail_config", Map.of("smtpHost", "smtp.example.com")),
                view("announcement", Map.of(
                        "announcementEnabled", true,
                        "announcementText", "notice",
                        "maintenanceMode", true))
        ));

        List<SysConfigDTO.View> result = controller.listConfigs(auth("ROLE_EDITOR")).getData();

        assertEquals(List.of("announcement"),
                result.stream().map(SysConfigDTO.View::configKey).toList());
        assertEquals(Map.of("announcementEnabled", true, "announcementText", "notice"),
                result.getFirst().configValue());
    }

    @Test
    void editorCannotReadAdministratorConfiguration() {
        assertThrows(AccessDeniedException.class,
                () -> controller.getConfig("mail_config", auth("ROLE_EDITOR")));
        verifyNoInteractions(configs);
    }

    @Test
    void editorCannotChangeMaintenanceFieldsThroughAnnouncementRecord() {
        SysConfigDTO.SaveRequest request = new SysConfigDTO.SaveRequest(
                "announcement", null, Map.of("maintenanceMode", true), null);

        assertThrows(AccessDeniedException.class,
                () -> controller.saveConfig(request, auth("ROLE_EDITOR")));
        verify(configs, never()).saveConfig(any(), any(), any(), any());
    }

    @Test
    void administratorHasFullConfigurationAccess() {
        when(configs.listMaskedConfigs()).thenReturn(List.of(
                view("mail_config", Map.of("smtpHost", "smtp.example.com"))));

        List<SysConfigDTO.View> result = controller.listConfigs(auth("ROLE_ADMIN")).getData();

        assertEquals("mail_config", result.getFirst().configKey());
    }

    @Test
    void announcementPatchIsMergedByTheTransactionalService() {
        SysConfigDTO.SaveRequest request = new SysConfigDTO.SaveRequest(
                "announcement", "公告", Map.of("announcementText", "new notice"), null);

        controller.saveConfig(request, auth("ROLE_ADMIN"));

        verify(configs).saveConfig("announcement", "公告", Map.of("announcementText", "new notice"), null);
        verify(configs, never()).getConfig(any());
    }

    /** 上传设置页只能在服务端清单里勾选，清单、缺省与上限都由这里给出 */
    @Test
    void describesEveryUploadCategoryWithItsFormatsDefaultAndCeiling() {
        List<AdminSystemController.UploadCategoryView> categories = controller.uploadCategories().getData();

        assertEquals(List.of("image", "video", "audio", "subtitle", "lyrics", "archive", "document"),
                categories.stream().map(AdminSystemController.UploadCategoryView::key).toList());
        assertEquals(1024, categories.getFirst().ceilingMb());
        assertEquals(new AdminSystemController.UploadCategoryView("archive", List.of("zip", "7z", "rar", "apk"), 2048, 20480),
                categories.get(5));
    }

    private static SysConfigDTO.View view(String key, Map<String, Object> value) {
        return new SysConfigDTO.View(key, key, value, null);
    }

    private static Authentication auth(String authority) {
        return new UsernamePasswordAuthenticationToken(
                "admin", "n/a", List.of(new SimpleGrantedAuthority(authority)));
    }
}
