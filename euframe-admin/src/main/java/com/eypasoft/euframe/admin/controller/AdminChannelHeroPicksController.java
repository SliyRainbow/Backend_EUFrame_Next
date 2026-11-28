package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.application.port.in.ManageChannelHeroPicksUseCase;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 各内容分区（视频、音乐、图集、文学、游戏）顶部 Hero 板块的编辑精选编排控制器。
 */
@RestController
@Validated
@PreAuthorize("hasRole('EDITOR')")
@RequestMapping("/api/v1/admin/content/highlights")
public class AdminChannelHeroPicksController {
    private final ManageChannelHeroPicksUseCase heroPicks;

    public AdminChannelHeroPicksController(ManageChannelHeroPicksUseCase heroPicks) {
        this.heroPicks = heroPicks;
    }

    @GetMapping(produces = "application/json")
    public ApiData<ManageChannelHeroPicksUseCase.ChannelPicks> getChannelPicks(@RequestParam ArticleType type) {
        return new ApiData<>(heroPicks.getChannelPicks(type));
    }

    @PutMapping(produces = "application/json")
    public ApiData<ManageChannelHeroPicksUseCase.ChannelPicks> replaceChannelPicks(
            @RequestParam ArticleType type,
            @Valid @RequestBody WriteRequest request,
            @AuthenticationPrincipal AuthenticatedUser editor
    ) {
        if (editor == null || editor.getId() == null) {
            throw new BusinessException(401, "请先登录");
        }
        List<ManageChannelHeroPicksUseCase.WritePick> picks = request.items().stream()
                .map(item -> new ManageChannelHeroPicksUseCase.WritePick(item.articleId(), item.recommendation()))
                .toList();
        return new ApiData<>(heroPicks.replaceChannelPicks(type, picks, request.version(), editor.getId()));
    }

    public record WriteRequest(
            @Min(0) long version,
            @NotNull @Size(max = ManageChannelHeroPicksUseCase.MAX_PICKS_PER_CHANNEL) List<@Valid PickInput> items
    ) { }

    public record PickInput(
            @NotNull @Positive Long articleId,
            @NotNull @Size(max = ManageChannelHeroPicksUseCase.MAX_RECOMMENDATION_LENGTH) String recommendation
    ) { }
}
