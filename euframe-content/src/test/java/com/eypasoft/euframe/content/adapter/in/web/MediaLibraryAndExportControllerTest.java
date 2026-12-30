package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.security.ClientIpResolver;
import com.eypasoft.euframe.content.application.port.in.ExportLiteratureUseCase;
import com.eypasoft.euframe.content.application.port.in.ManageMediaAssetsUseCase;
import com.eypasoft.euframe.content.application.query.GeneratedLiteratureFile;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.LiteratureExportFormat;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import java.nio.file.Files;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MediaLibraryAndExportControllerTest {
    @Test
    void mutationsUseTheAuthenticatedOwnerAndRejectGuests() {
        var useCase = mock(ManageMediaAssetsUseCase.class);
        var controller = new MediaAssetManagementController(useCase);
        assertEquals(401, assertThrows(BusinessException.class, () -> controller.delete(null, 7)).getStatus());
        verifyNoInteractions(useCase);
        var user = mock(AuthenticatedUser.class);
        when(user.getId()).thenReturn(42L);
        controller.rename(user, 7, new MediaAssetManagementController.RenameRequest("新名称.mp4"));
        controller.delete(user, 7);
        var batchResult = new ManageMediaAssetsUseCase.BatchDeleteResult(java.util.List.of("7"), java.util.List.of());
        when(useCase.batchDelete(42L, java.util.List.of(7L, 8L))).thenReturn(batchResult);
        assertEquals(batchResult, controller.batchDelete(user, new MediaAssetManagementController.BatchDeleteRequest(java.util.List.of(7L, 8L))).data());
        assertEquals(401, assertThrows(BusinessException.class,
                () -> controller.batchDelete(null, new MediaAssetManagementController.BatchDeleteRequest(java.util.List.of(7L)))).getStatus());
        verify(useCase).rename(42, 7, "新名称.mp4");
        verify(useCase).delete(42, 7);
        verify(useCase).batchDelete(42L, java.util.List.of(7L, 8L));
    }

    @Test
    void downloadGuardRunsBeforeReadingBookData() {
        var useCase = mock(ExportLiteratureUseCase.class);
        var guard = mock(DownloadRateGuard.class);
        doThrow(new BusinessException(401, "请先登录")).when(guard).enforce(isNull(), any());
        var controller = new LiteratureExportController(useCase, viewer -> ContentRating.GENERAL, guard, mock(ClientIpResolver.class));
        assertThrows(BusinessException.class, () -> controller.download(1, LiteratureExportFormat.TXT, null,
                new MockHttpServletRequest(), new MockHttpServletResponse()));
        verifyNoInteractions(useCase);
    }

    @Test
    void downloadSendsAnAttachmentWithoutSharedCachingAndRemovesTheTemporaryFile() throws Exception {
        var useCase = mock(ExportLiteratureUseCase.class);
        var directory = Files.createTempDirectory("ebook-controller-test-");
        var path = directory.resolve("book.txt");
        Files.writeString(path, "中文正文");
        when(useCase.export(1, null, ContentRating.GENERAL, LiteratureExportFormat.TXT))
                .thenReturn(new GeneratedLiteratureFile(path, "小说.txt", LiteratureExportFormat.TXT));
        var response = new MockHttpServletResponse();
        var controller = new LiteratureExportController(useCase, viewer -> ContentRating.GENERAL,
                mock(DownloadRateGuard.class), mock(ClientIpResolver.class));
        controller.download(1, LiteratureExportFormat.TXT, null, new MockHttpServletRequest(), response);
        assertEquals("中文正文", response.getContentAsString());
        assertEquals("private, no-store", response.getHeader("Cache-Control"));
        assertTrue(response.getHeader("Content-Disposition").startsWith("attachment;"));
        assertFalse(Files.exists(path));
        assertFalse(Files.exists(directory));
    }
}
