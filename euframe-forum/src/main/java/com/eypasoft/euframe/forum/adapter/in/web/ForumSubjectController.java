package com.eypasoft.euframe.forum.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.forum.application.port.in.ForumSubjectUseCase;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/forum/subjects")
public class ForumSubjectController {
    private final ForumSubjectUseCase subjects;

    public ForumSubjectController(ForumSubjectUseCase subjects) { this.subjects = subjects; }

    @GetMapping(produces = "application/json")
    public ApiData<List<ForumSubjectUseCase.Subject>> discover(@RequestParam(required = false) String query,
            @RequestParam(defaultValue = "8") int size, @AuthenticationPrincipal AuthenticatedUser user, Authentication authentication) {
        return new ApiData<>(subjects.discover(query, size, ForumViewerResolver.resolve(user, authentication)));
    }

    @GetMapping(value = "/{id}", produces = "application/json")
    public ApiData<ForumSubjectUseCase.Subject> get(@PathVariable long id,
            @AuthenticationPrincipal AuthenticatedUser user, Authentication authentication) {
        return new ApiData<>(subjects.get(id, ForumViewerResolver.resolve(user, authentication)));
    }
}
