package com.eypasoft.euframe.common.utils;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 公开展示的图片只认站内媒体资产地址与 https 地址；与库里的 CHECK 同口径。 */
class UploadedImageUrlsTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "https://cdn.example.com/frames/sakura.png",
            "https://cdn.example.com/a.png?x-oss-process=image/resize,w_200",
            "/api/content/media-assets/7350/content"
    })
    void acceptsHostedUploads(String url) {
        assertTrue(UploadedImageUrls.isAcceptable(url));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            "http://cdn.example.com/a.png",
            "HTTPS://cdn.example.com/a.png",
            "https://cdn.example.com",
            "https://user:pass@cdn.example.com/a.png",
            "javascript:alert(1)",
            "data:image/png;base64,AAAA",
            "//cdn.example.com/a.png",
            // 老上传通道的地址已并入统一管线，不再收
            "/api/uploads/2026/10/frame.png",
            "/api/uploads/../secrets.png",
            "/api/uploads/a b.png",
            "/static/a.png",
            "/api/content/media-assets/0/content",
            "/api/content/media-assets/12/content?disposition=attachment",
            "/api/content/media-assets/12/access-url",
            "/api/content/media-assets/1234567890123456789/content"
    })
    void rejectsEverythingElse(String url) {
        assertFalse(UploadedImageUrls.isAcceptable(url));
    }
}
