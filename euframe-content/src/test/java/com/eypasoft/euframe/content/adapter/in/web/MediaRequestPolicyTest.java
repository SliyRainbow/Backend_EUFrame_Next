package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort.Disposition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Same rule as the media gateway's policy.js: the site may embed a file, or navigate to a download. */
class MediaRequestPolicyTest {

    private final MediaRequestPolicy policy = new MediaRequestPolicy(List.of(" https://eqmemory.cn ", "https://next.eqmemory.cn"));

    @ParameterizedTest
    @ValueSource(strings = {"image", "video", "audio", "track", "empty"})
    void aPageOfTheSiteMayEmbedTheFile(String destination) {
        assertThat(policy.allows(request("same-origin", destination, "no-cors"), Disposition.INLINE)).isTrue();
        assertThat(policy.allows(request("same-site", destination, "cors"), Disposition.INLINE)).isTrue();
    }

    @Test
    void theAddressOpenedAsAPageIsRefused() {
        // typed or pasted into the address bar, or "open image in new tab"
        assertThat(policy.allows(request("none", "document", "navigate"), Disposition.INLINE)).isFalse();
        assertThat(policy.allows(request("same-origin", "document", "navigate"), Disposition.INLINE)).isFalse();
        assertThat(policy.allows(request("same-origin", "iframe", "navigate"), Disposition.INLINE)).isFalse();
    }

    @Test
    void otherSitesAreRefused() {
        assertThat(policy.allows(request("cross-site", "image", "no-cors"), Disposition.INLINE)).isFalse();
        assertThat(policy.allows(request("cross-site", "document", "navigate"), Disposition.ATTACHMENT)).isFalse();
    }

    @Test
    void aDownloadIsANavigationFromTheSite() {
        assertThat(policy.allows(request("same-origin", "document", "navigate"), Disposition.ATTACHMENT)).isTrue();
        assertThat(policy.allows(request("none", "document", "navigate"), Disposition.ATTACHMENT)).isFalse();
        assertThat(policy.allows(request("same-origin", "image", "no-cors"), Disposition.ATTACHMENT)).isFalse();
        // the site's Nitro proxy forwards the navigation with Sec-Fetch-Mode rewritten to cors
        assertThat(policy.allows(request("same-origin", "document", "cors"), Disposition.ATTACHMENT)).isTrue();
    }

    @Test
    void withoutFetchMetadataTheSiteMustBeNamedAsOriginOrReferrer() {
        MockHttpServletRequest tool = new MockHttpServletRequest();
        assertThat(policy.allows(tool, Disposition.INLINE)).isFalse();

        MockHttpServletRequest referred = new MockHttpServletRequest();
        referred.addHeader("Referer", "https://next.eqmemory.cn/gallery/1?page=2");
        assertThat(policy.allows(referred, Disposition.INLINE)).isTrue();

        MockHttpServletRequest fromOrigin = new MockHttpServletRequest();
        fromOrigin.addHeader("Origin", "https://eqmemory.cn");
        assertThat(policy.allows(fromOrigin, Disposition.INLINE)).isTrue();

        MockHttpServletRequest elsewhere = new MockHttpServletRequest();
        elsewhere.addHeader("Origin", "null");
        elsewhere.addHeader("Referer", "https://eqmemory.cn.example.org/");
        assertThat(policy.allows(elsewhere, Disposition.INLINE)).isFalse();

        MockHttpServletRequest malformed = new MockHttpServletRequest();
        malformed.addHeader("Referer", "not a url");
        assertThat(policy.allows(malformed, Disposition.INLINE)).isFalse();
    }

    private static MockHttpServletRequest request(String site, String destination, String mode) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Sec-Fetch-Site", site);
        request.addHeader("Sec-Fetch-Dest", destination);
        request.addHeader("Sec-Fetch-Mode", mode);
        return request;
    }
}
