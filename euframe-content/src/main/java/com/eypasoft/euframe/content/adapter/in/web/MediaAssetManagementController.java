package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.application.port.in.ManageMediaAssetsUseCase;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/media")
@Validated
public class MediaAssetManagementController {
    private final ManageMediaAssetsUseCase assets;

    public MediaAssetManagementController(ManageMediaAssetsUseCase assets) { this.assets = assets; }

    @PatchMapping("/{assetId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void rename(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable @Positive long assetId,
                               @RequestBody @Valid RenameRequest request) {
        assets.rename(AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录"), assetId, request.filename());
    }

    @DeleteMapping("/{assetId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable @Positive long assetId) {
        assets.delete(AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录"), assetId);
    }

    @PostMapping(value = "/batch/delete", produces = "application/json")
    public ApiData<ManageMediaAssetsUseCase.BatchDeleteResult> batchDelete(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestBody @Valid BatchDeleteRequest request
    ) {
        return new ApiData<>(assets.batchDelete(
                AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录"), request.assetIds()));
    }

    public record RenameRequest(@NotBlank @Size(max = 255) String filename) { }

    public record BatchDeleteRequest(
            @NotEmpty @Size(max = ManageMediaAssetsUseCase.MAX_BATCH_SIZE) List<@NotNull @Positive Long> assetIds
    ) { }
}
