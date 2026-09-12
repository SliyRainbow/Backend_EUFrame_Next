package com.eypasoft.euframe.common.controller;

import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.common.service.StorageService;
import com.eypasoft.euframe.common.utils.RateLimiter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileControllerTest {

    private FileController controller;
    private StorageService storage;
    private RateLimiter rateLimiter;

    @BeforeEach
    void setUp() {
        storage = mock(StorageService.class);
        rateLimiter = mock(RateLimiter.class);
        BusinessClock clock = mock(BusinessClock.class);
        when(clock.today()).thenReturn(java.time.LocalDate.of(2026, 3, 1));
        controller = new FileController(storage, rateLimiter, clock);
    }

    @Test
    void acceptsValidJpeg() {
        byte[] jpeg = {
                (byte) 0xFF, (byte) 0xD8,
                (byte) 0xFF, (byte) 0xC0, 0x00, 0x11, 0x08,
                0x00, 0x20, 0x00, 0x20,
                0x03, 0x01, 0x11, 0x00, 0x02, 0x11, 0x00, 0x03, 0x11, 0x00,
                (byte) 0xFF, (byte) 0xD9
        };
        MockMultipartFile file = new MockMultipartFile("file", "avatar.jpg", "image/jpeg", jpeg);
        when(storage.upload(any(), anyString(), anyString())).thenReturn("/api/uploads/avatar.jpg");

        Result<String> result = controller.upload(file);

        assertThat(result.getCode()).isEqualTo(200);
        assertThat(result.getData()).isEqualTo("/api/uploads/avatar.jpg");
        verify(storage).upload(any(), anyString(), anyString());
    }

    @Test
    void rejectsSvgEvenWhenDeclaredAsImage() {
        MockMultipartFile file = new MockMultipartFile(
                "file", "avatar.svg", "image/svg+xml", "<svg><script>alert(1)</script></svg>".getBytes());

        Result<String> result = controller.upload(file);

        assertThat(result.getCode()).isNotEqualTo(200);
        verify(storage, never()).upload(any(), anyString(), anyString());
    }

    @Test
    void rejectsMismatchedMimeAndForgedExtension() {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        MockMultipartFile file = new MockMultipartFile("file", "avatar.jpg", "image/png", png);

        Result<String> result = controller.upload(file);

        assertThat(result.getCode()).isNotEqualTo(200);
        verify(storage, never()).upload(any(), anyString(), anyString());
    }

    @Test
    void rejectsInvalidMagicBytes() {
        MockMultipartFile file = new MockMultipartFile(
                "file", "avatar.png", "image/png", "<html>not an image</html>".getBytes());

        Result<String> result = controller.upload(file);

        assertThat(result.getCode()).isNotEqualTo(200);
        verify(storage, never()).upload(any(), anyString(), anyString());
    }
}
