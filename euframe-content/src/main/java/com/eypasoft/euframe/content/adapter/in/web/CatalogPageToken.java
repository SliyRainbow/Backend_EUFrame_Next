package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.in.ReadPublicCatalog.Article;
import com.eypasoft.euframe.content.domain.model.ArticleType;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;

/** Opaque keyset position bound to the requested filter; authorization is re-evaluated on every page. */
record CatalogPageToken(Instant time, long id) {
    static String next(Article last, ArticleType type) {
        String value = "1|" + filter(type) + "|" + last.publishedAt() + "|" + last.id();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.US_ASCII));
    }

    static CatalogPageToken parse(String token, ArticleType type) {
        if (token == null) return new CatalogPageToken(null, 0);
        try {
            if (token.length() > 128) throw invalid();
            String value = new String(Base64.getUrlDecoder().decode(token), StandardCharsets.US_ASCII);
            String[] fields = value.split("[|]", -1);
            if (fields.length != 4 || !"1".equals(fields[0]) || !filter(type).equals(fields[1])) throw invalid();
            long id = Long.parseLong(fields[3]);
            Instant time = Instant.parse(fields[2]);
            if (id < 1 || time.isBefore(Instant.parse("0001-01-01T00:00:00Z")) || time.isAfter(Instant.parse("9999-12-31T23:59:59Z"))) throw invalid();
            return new CatalogPageToken(time, id);
        } catch (IllegalArgumentException | DateTimeParseException invalidToken) {
            throw invalid();
        }
    }

    private static String filter(ArticleType type) {
        return type == null ? "*" : type.name();
    }

    private static BusinessException invalid() {
        return new BusinessException(400, "catalog.invalid_page_token", "分页令牌无效或筛选条件已变化");
    }
}
