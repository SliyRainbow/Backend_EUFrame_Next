package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.application.port.in.GetOwnedMediaAssetsUseCase;
import com.eypasoft.euframe.content.api.query.MediaAssetCatalogView;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.List;

@RestController
@RequestMapping("/api/v1/media")
@Validated
public class MediaAssetCatalogController {
    private final GetOwnedMediaAssetsUseCase mediaAssets;

    public MediaAssetCatalogController(GetOwnedMediaAssetsUseCase mediaAssets) {
        this.mediaAssets = mediaAssets;
    }

    @GetMapping(produces = "application/json")
    public ApiData<MediaAssetCatalogView.Page> list(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(required = false) MediaKind kind,
            @RequestParam(defaultValue = "READY") MediaAssetStatus status,
            @RequestParam(required = false) @Size(max = 100) String keyword,
            @RequestParam(required = false) @Size(max = 256) String cursor,
            @RequestParam(defaultValue = "30") @Min(1) @Max(100) int size
    ) {
        return new ApiData<>(mediaAssets.list(requireOwner(user), kind, status, keyword, cursor, size));
    }

    @GetMapping(value = "/lookup", produces = "application/json")
    public ApiData<List<MediaAssetCatalogView.Summary>> lookup(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam @Size(max = 2000) String ids
    ) {
        return new ApiData<>(mediaAssets.lookup(requireOwner(user), Arrays.asList(ids.split(",", -1))));
    }

    private static long requireOwner(AuthenticatedUser user) {
        if (user == null || user.getId() == null || user.getId() <= 0) {
            throw new BusinessException(401, "authentication required");
        }
        return user.getId();
    }
}
