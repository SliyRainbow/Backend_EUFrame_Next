package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.application.port.in.ManageEditorRecommendationUseCase;
import com.eypasoft.euframe.content.application.query.EditorRecommendationView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Validated
@PreAuthorize("hasRole('EDITOR')")
@RequestMapping("/api/admin/content/{id}/editor-recommendation")
public class AdminEditorRecommendationController {
    private final ManageEditorRecommendationUseCase recommendations;

    public AdminEditorRecommendationController(ManageEditorRecommendationUseCase recommendations) {
        this.recommendations = recommendations;
    }

    @GetMapping
    public Result<EditorRecommendationView> get(@PathVariable @Positive long id) {
        return Result.success(recommendations.get(id));
    }

    @PutMapping
    public Result<EditorRecommendationView> update(@PathVariable @Positive long id,
            @Valid @RequestBody WriteRequest request, @AuthenticationPrincipal AuthenticatedUser editor) {
        if (editor == null || editor.getId() == null) return Result.error(401, "请先登录");
        return Result.success(recommendations.update(id, request.text(), request.version(), editor.getId()));
    }

    public record WriteRequest(@NotNull @Size(max = 300) String text, @Min(0) long version) { }
}
