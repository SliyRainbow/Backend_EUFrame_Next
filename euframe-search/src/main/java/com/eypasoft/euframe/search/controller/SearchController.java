package com.eypasoft.euframe.search.controller;

import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.search.dto.SearchResponse;
import com.eypasoft.euframe.search.service.SearchService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/search")
public class SearchController {

    @Autowired
    private SearchService searchService;

    @GetMapping("/suggest")
    public Result<List<String>> suggest(@RequestParam String keyword) {
        if (keyword == null || keyword.trim().isEmpty()) return Result.success(List.of());
        return Result.success(searchService.getSuggestions(keyword));
    }

    // 综合概览 (All Tab)
    @GetMapping("/overview")
    public Result<SearchResponse> overview(@RequestParam String keyword) {
        if (keyword == null || keyword.trim().isEmpty()) return Result.success(new SearchResponse());
        return Result.success(searchService.searchOverview(keyword));
    }

    @GetMapping("/result")
    public Result<?> searchResult(
            @RequestParam String keyword,
            @RequestParam String type,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        if (keyword == null || keyword.trim().isEmpty()) return Result.success(null);
        return Result.success(searchService.searchByType(keyword, type, page, size));
    }
}