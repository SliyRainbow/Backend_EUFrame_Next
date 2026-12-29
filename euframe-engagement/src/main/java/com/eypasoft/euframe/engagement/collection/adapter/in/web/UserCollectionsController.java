package com.eypasoft.euframe.engagement.collection.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.engagement.collection.application.port.in.CollectionFolderUseCase;
import com.eypasoft.euframe.engagement.collection.domain.CollectionFolder;
import jakarta.validation.constraints.Positive;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/users")
@Validated
public class UserCollectionsController {
    private final CollectionFolderUseCase folders;

    public UserCollectionsController(CollectionFolderUseCase folders) {
        this.folders = folders;
    }

    @GetMapping(value = "/{userId}/collections", produces = "application/json")
    public ApiData<List<CollectionFolder>> listByUser(
            @PathVariable @Positive long userId,
            @AuthenticationPrincipal AuthenticatedUser viewer
    ) {
        Long viewerId = viewer == null ? null : viewer.getId();
        return new ApiData<>(folders.listByOwner(userId, viewerId));
    }
}
