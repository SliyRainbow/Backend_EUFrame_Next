package com.eypasoft.euframe.forum.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.forum.application.port.in.ForumHighlightsUseCase;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/forum/highlights")
public class ForumHighlightsController {
    private final ForumHighlightsUseCase highlights;

    public ForumHighlightsController(ForumHighlightsUseCase highlights) { this.highlights = highlights; }

    @GetMapping(produces = "application/json")
    public ApiData<List<ForumHighlightsUseCase.Highlight>> list() { return new ApiData<>(highlights.listPublic()); }
}
