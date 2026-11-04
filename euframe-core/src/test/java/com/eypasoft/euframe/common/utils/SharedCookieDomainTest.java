package com.eypasoft.euframe.common.utils;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SharedCookieDomainTest {

    @Test
    void theSiteAndAnotherOfItsHostsShareTheirParentDomain() {
        assertThat(SharedCookieDomain.of("eqmemory.cn", "file.eqmemory.cn")).contains("eqmemory.cn");
        assertThat(SharedCookieDomain.of("next.eqmemory.cn", "file.eqmemory.cn")).contains("eqmemory.cn");
        assertThat(SharedCookieDomain.of("Next.EqMemory.cn.", "file.next.eqmemory.cn")).contains("next.eqmemory.cn");
    }

    @Test
    void hostsOfDifferentSitesShareNothing() {
        assertThat(SharedCookieDomain.of("eqmemory.cn", "file.example.com")).isEmpty();
        assertThat(SharedCookieDomain.of("eqmemory.cn", "cn")).isEmpty();
        assertThat(SharedCookieDomain.of("localhost", "file.eqmemory.cn")).isEmpty();
        assertThat(SharedCookieDomain.of("127.0.0.1", "file.eqmemory.cn")).isEmpty();
        assertThat(SharedCookieDomain.of("[::1]", "file.eqmemory.cn")).isEmpty();
        assertThat(SharedCookieDomain.of("eqmemory..cn", "file.eqmemory.cn")).isEmpty();
        assertThat(SharedCookieDomain.of(null, "file.eqmemory.cn")).isEmpty();
    }

    @Test
    void readsTheHostOfAbsoluteAddressesOnly() {
        assertThat(SharedCookieDomain.hostOf("https://File.EqMemory.cn")).contains("file.eqmemory.cn");
        assertThat(SharedCookieDomain.hostOf(" http://localhost:3000/ ")).contains("localhost");
        assertThat(SharedCookieDomain.hostOf("/media")).isEmpty();
        assertThat(SharedCookieDomain.hostOf("ftp://file.eqmemory.cn")).isEmpty();
        assertThat(SharedCookieDomain.hostOf("https://[bad")).isEmpty();
        assertThat(SharedCookieDomain.hostOf(null)).isEmpty();
    }
}
