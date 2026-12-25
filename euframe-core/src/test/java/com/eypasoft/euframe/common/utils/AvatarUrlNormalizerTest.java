package com.eypasoft.euframe.common.utils;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AvatarUrlNormalizerTest {
    @Test
    void upgradesExactTrustedTencentHttpAndPreservesSuffix() {
        assertEquals(
                "https://q3.qlogo.cn/g?b=qq&nk=7&s=100#avatar",
                AvatarUrlNormalizer.normalizeForWrite("http://q3.qlogo.cn/g?b=qq&nk=7&s=100#avatar")
        );
        assertEquals(
                "https://Q1.QLOGO.CN/path?a=1",
                AvatarUrlNormalizer.normalizeForWrite("HTTP://Q1.QLOGO.CN/path?a=1")
        );
    }

    @Test
    void preservesHttpsAndRelativeValues() {
        assertEquals("https://cdn.example.com/a.png", AvatarUrlNormalizer.normalizeForWrite("https://cdn.example.com/a.png"));
        assertEquals("/uploads/a.png", AvatarUrlNormalizer.normalizeForWrite("/uploads/a.png"));
        assertEquals("https://qzapp.qlogo.cn/app/1/2?size=100",
                AvatarUrlNormalizer.normalizeForWrite("//qzapp.qlogo.cn/app/1/2?size=100"));
    }

    @Test
    void rejectsUntrustedHttpLookalikesAndUserInfo() {
        assertThrows(BusinessException.class, () -> AvatarUrlNormalizer.normalizeForWrite("http://example.com/a.png"));
        assertThrows(BusinessException.class, () -> AvatarUrlNormalizer.normalizeForWrite("http://q1.qlogo.cn.evil.example/a.png"));
        assertThrows(BusinessException.class, () -> AvatarUrlNormalizer.normalizeForWrite("http://evil.example@q1.qlogo.cn/a.png"));
        assertThrows(BusinessException.class, () -> AvatarUrlNormalizer.normalizeForWrite("http://q1.qlogo.cn@evil.example/a.png"));
        assertThrows(BusinessException.class, () -> AvatarUrlNormalizer.normalizeForWrite("/\\evil.example/a.png"));
        assertThrows(BusinessException.class, () -> AvatarUrlNormalizer.normalizeForWrite("../evil/a.png"));
        assertThrows(BusinessException.class, () -> AvatarUrlNormalizer.normalizeForWrite("javascript:alert(1)"));
    }

    @Test
    void responseFallbackDoesNotExposeUnsafeLegacyData() {
        assertEquals("", AvatarUrlNormalizer.normalizeForResponse("http://example.com/a.png"));
    }
}
