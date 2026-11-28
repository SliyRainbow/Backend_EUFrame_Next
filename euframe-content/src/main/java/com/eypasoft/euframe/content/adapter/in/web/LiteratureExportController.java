package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.security.ClientIpResolver;
import com.eypasoft.euframe.content.application.port.in.ExportLiteratureUseCase;
import com.eypasoft.euframe.content.application.port.in.GetViewerContentRatingUseCase;
import com.eypasoft.euframe.content.domain.model.LiteratureExportFormat;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

@RestController
@RequestMapping("/api/v1/content/articles/{articleId}/export")
public class LiteratureExportController {
    private final ExportLiteratureUseCase exports;
    private final GetViewerContentRatingUseCase ratings;
    private final DownloadRateGuard downloads;
    private final ClientIpResolver addresses;

    public LiteratureExportController(ExportLiteratureUseCase exports, GetViewerContentRatingUseCase ratings,
                                      DownloadRateGuard downloads, ClientIpResolver addresses) {
        this.exports = exports;
        this.ratings = ratings;
        this.downloads = downloads;
        this.addresses = addresses;
    }

    @GetMapping
    public void download(@PathVariable long articleId, @RequestParam LiteratureExportFormat format,
                         @AuthenticationPrincipal AuthenticatedAccount viewer,
                         HttpServletRequest request, HttpServletResponse response) throws IOException {
        Long viewerId = viewer == null ? null : viewer.getId();
        downloads.enforce(viewerId, addresses.resolve(request));
        try (var file = exports.export(articleId, viewerId, ratings.viewerRating(viewer), format)) {
            response.setContentType(file.format().mimeType());
            response.setContentLengthLong(Files.size(file.path()));
            response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store");
            response.setHeader("X-Content-Type-Options", "nosniff");
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                    .filename(file.filename(), StandardCharsets.UTF_8).build().toString());
            Files.copy(file.path(), response.getOutputStream());
        }
    }
}
