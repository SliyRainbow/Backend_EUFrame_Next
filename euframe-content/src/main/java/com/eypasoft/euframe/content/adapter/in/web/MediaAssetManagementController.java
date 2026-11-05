package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.application.port.in.ManageMediaAssetsUseCase;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/content/media-assets")
@Validated
public class MediaAssetManagementController {
    private final ManageMediaAssetsUseCase assets;

    public MediaAssetManagementController(ManageMediaAssetsUseCase assets) { this.assets = assets; }

    @PatchMapping("/{assetId}")
    public Result<Void> rename(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable @Positive long assetId,
                               @RequestBody @Valid RenameRequest request) {
        assets.rename(owner(user), assetId, request.filename());
        return Result.success(null);
    }

    @DeleteMapping("/{assetId}")
    public Result<Void> delete(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable @Positive long assetId) {
        assets.delete(owner(user), assetId);
        return Result.success(null);
    }

    public record RenameRequest(@NotBlank @Size(max = 255) String filename) { }

    private static long owner(AuthenticatedUser user) {
        if (user == null || user.getId() == null || user.getId() <= 0) throw new BusinessException(401, "请先登录");
        return user.getId();
    }
}
