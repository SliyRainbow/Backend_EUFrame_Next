package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort.BrowserSession;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.Optional;

class MediaSessionCookiesTest {

    private static final String SESSION = "sZ0wJ8m2Qy3vX1tK7pL4nR9cF6hD5bG2aE8uW0iO3yT";

    @Test
    void issuesARandomHttpOnlySessionForTheWholeSite() {
        MediaSessionCookies cookies = new MediaSessionCookies(true, () -> Optional.of("eqmemory.cn"));
        MockHttpServletResponse first = new MockHttpServletResponse();
        MockHttpServletResponse second = new MockHttpServletResponse();

        BrowserSession one = cookies.issue(first);
        BrowserSession two = cookies.issue(second);

        assertThat(one).isNotEqualTo(two);
        assertThat(first.getHeader("Set-Cookie"))
                .startsWith("euframe_media=" + one.value() + ";")
                .contains("Path=/", "Domain=eqmemory.cn", "Max-Age=15552000", "Secure", "HttpOnly", "SameSite=Lax");
    }

    @Test
    void withoutADomainTheCookieStaysOnTheSitesHost() {
        MockHttpServletResponse response = new MockHttpServletResponse();
        new MediaSessionCookies(false, Optional::empty).issue(response);
        assertThat(response.getHeader("Set-Cookie")).doesNotContain("Domain=", "Secure");
    }

    @Test
    void existingHostOnlySessionIsSharedWithTheGatewayWithoutChangingItsBinding() {
        MediaSessionCookies cookies = new MediaSessionCookies(true, () -> Optional.of("eqmemory.cn"));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie("euframe_media", SESSION));
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertThat(cookies.ensure(request, response).value()).isEqualTo(SESSION);
        assertThat(response.getHeaders("Set-Cookie")).hasSize(2);
        assertThat(response.getHeaders("Set-Cookie").get(0)).contains("Max-Age=0").doesNotContain("Domain=");
        assertThat(response.getHeaders("Set-Cookie").get(1))
                .startsWith("euframe_media=" + SESSION + ";").contains("Domain=eqmemory.cn", "Secure", "HttpOnly");
    }

    @Test
    void reusesAWellFormedSessionAndIgnoresAnythingElse() {
        MediaSessionCookies cookies = new MediaSessionCookies(false, Optional::empty);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie("euframe_media", "short"), new Cookie("other", SESSION), new Cookie("euframe_media", SESSION));
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(cookies.ensure(request, response).value()).isEqualTo(SESSION);
        assertThat(response.getHeader("Set-Cookie")).isNull();

        MockHttpServletRequest malformed = new MockHttpServletRequest();
        malformed.setCookies(new Cookie("euframe_media", SESSION + "x"));
        assertThat(cookies.read(malformed)).isEmpty();
    }

    @Test
    void theSessionEndpointGivesABrowserItsSessionOnce() {
        MediaSessionController controller = new MediaSessionController(new MediaSessionCookies(false, Optional::empty));
        MockHttpServletResponse fresh = new MockHttpServletResponse();

        var response = controller.mediaSession(new MockHttpServletRequest(), fresh);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(fresh.getHeader("Set-Cookie")).startsWith("euframe_media=");

        MockHttpServletRequest returning = new MockHttpServletRequest();
        returning.setCookies(new Cookie("euframe_media", SESSION));
        MockHttpServletResponse again = new MockHttpServletResponse();
        controller.mediaSession(returning, again);
        assertThat(again.getHeader("Set-Cookie")).isNull();
    }
}
