package com.eypasoft.euframe.oauth;

import org.springframework.core.Ordered;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

@RestControllerAdvice(assignableTypes = OAuthController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class OAuthErrorAdvice {
    @ExceptionHandler(OAuthError.class)
    public ResponseEntity<Map<String, String>> oauthError(OAuthError error) {
        var response = ResponseEntity.status(error.status()).cacheControl(CacheControl.noStore());
        if (error.status() == HttpStatus.UNAUTHORIZED) response.header(HttpHeaders.WWW_AUTHENTICATE, "Basic realm=\"EUFrame OAuth\"");
        if (error.status() == HttpStatus.TOO_MANY_REQUESTS) response.header(HttpHeaders.RETRY_AFTER, "60");
        return response.body(Map.of("error", error.getMessage()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> invalidBody() {
        return oauthError(OAuthError.invalidRequest());
    }

    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<Map<String, String>> unavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.RETRY_AFTER, "5").body(Map.of("error", "temporarily_unavailable"));
    }
}
