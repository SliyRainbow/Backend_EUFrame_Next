package com.eypasoft.euframe.common.utils;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BrowserOriginTest {

    @Test
    void reducesAnAbsoluteAddressToItsOrigin() {
        assertThat(BrowserOrigin.of("https://File.EqMemory.cn")).contains("https://file.eqmemory.cn");
        assertThat(BrowserOrigin.of(" https://acct.r2.cloudflarestorage.com/eypabucket/uploads/a.png?X-Amz=1#x "))
                .contains("https://acct.r2.cloudflarestorage.com");
        assertThat(BrowserOrigin.of("https://file.eqmemory.cn:443/")).contains("https://file.eqmemory.cn");
        assertThat(BrowserOrigin.of("https://file.eqmemory.cn:8443")).contains("https://file.eqmemory.cn:8443");
    }

    @Test
    void plainHttpCountsOnlyOnThisMachine() {
        assertThat(BrowserOrigin.of("http://localhost:9000/bucket")).contains("http://localhost:9000");
        assertThat(BrowserOrigin.of("http://127.0.0.1:80")).contains("http://127.0.0.1");
        assertThat(BrowserOrigin.of("http://[::1]:9000")).contains("http://[::1]:9000");
        assertThat(BrowserOrigin.of("http://file.eqmemory.cn")).isEmpty();
    }

    @Test
    void anythingElseHasNoOrigin() {
        assertThat(BrowserOrigin.of("/media")).isEmpty();
        assertThat(BrowserOrigin.of("//file.eqmemory.cn/x")).isEmpty();
        assertThat(BrowserOrigin.of("ftp://file.eqmemory.cn")).isEmpty();
        assertThat(BrowserOrigin.of("https://user:pass@file.eqmemory.cn")).isEmpty();
        assertThat(BrowserOrigin.of("https://file.eqmemory.cn; script-src *")).isEmpty();
        assertThat(BrowserOrigin.of("https://*.eqmemory.cn")).isEmpty();
        assertThat(BrowserOrigin.of("")).isEmpty();
        assertThat(BrowserOrigin.of(null)).isEmpty();
    }
}
