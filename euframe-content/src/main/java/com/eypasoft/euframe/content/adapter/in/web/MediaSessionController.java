package com.eypasoft.euframe.content.adapter.in.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Gives a browser its media session before its first page renders. The site's server calls this while
 * rendering a page for a browser without the cookie and passes the cookie on with the page, so the many
 * media requests of that page share one session instead of each starting their own.
 */
@RestController
public class MediaSessionController {

    private final MediaSessionCookies sessions;

    public MediaSessionController(MediaSessionCookies sessions) {
        this.sessions = sessions;
    }

    @GetMapping("/api/v1/media/session")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> mediaSession(HttpServletRequest request, HttpServletResponse response) {
        sessions.ensure(request, response);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
