package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.forum.application.port.in.ForumHighlightsUseCase;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@PreAuthorize("hasRole('EDITOR')")
@RequestMapping("/api/v1/admin/forum/highlights")
public class AdminForumHighlightsController {
    private final ForumHighlightsUseCase highlights;

    public AdminForumHighlightsController(ForumHighlightsUseCase highlights) { this.highlights = highlights; }

    @GetMapping(produces = "application/json")
    public ApiData<List<ForumHighlightsUseCase.Slot>> list() { return new ApiData<>(highlights.listSlots()); }

    @PutMapping(produces = "application/json")
    public ApiData<List<ForumHighlightsUseCase.Slot>> replace(@Valid @RequestBody WriteRequest request,
            @AuthenticationPrincipal AuthenticatedUser editor) {
        if (editor == null || editor.getId() == null) throw new BusinessException(401, "请先登录");
        return new ApiData<>(highlights.replace(request.slots(), editor.getId()));
    }

    public record WriteRequest(@NotNull @Size(min = 5, max = 5) List<ForumHighlightsUseCase.WriteSlot> slots) { }
}
