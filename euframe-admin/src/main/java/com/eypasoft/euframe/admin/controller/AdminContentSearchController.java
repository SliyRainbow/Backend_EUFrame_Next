package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.content.api.ManageContentSearchIndexUseCase;
import com.eypasoft.euframe.content.api.ManageContentSearchIndexUseCase.SynonymSnapshot;
import com.eypasoft.euframe.content.api.query.ContentSearchEngineStatusView;
import com.eypasoft.euframe.forum.api.ManageForumSearchIndexUseCase;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Optional;

/**
 * 管理后台全文检索引擎状态与同义词词典对账控制器。
 *
 * <p>权限分层：{@code EDITOR} 与 {@code ADMIN} 均可查看状态及触发增量/同义词立即同步（{@code full=false}）；
 * 涉及全表扫描与临时索引蓝绿切换的全量重建（{@code full=true}）严格限定为 {@code ADMIN} 专属操作。</p>
 */
@RestController
@PreAuthorize("hasRole('EDITOR')")
@RequestMapping("/api/v1/admin/content/search")
@Validated
public class AdminContentSearchController {
    private final ManageContentSearchIndexUseCase contentSearchIndex;
    private final ManageForumSearchIndexUseCase forumSearchIndex;

    public AdminContentSearchController(ManageContentSearchIndexUseCase contentSearchIndex) {
        this(contentSearchIndex, Optional.empty());
    }

    @Autowired
    public AdminContentSearchController(
            ManageContentSearchIndexUseCase contentSearchIndex,
            Optional<ManageForumSearchIndexUseCase> forumSearchIndex
    ) {
        this.contentSearchIndex = contentSearchIndex;
        this.forumSearchIndex = forumSearchIndex.orElse(null);
    }

    @GetMapping(value = "/status", produces = "application/json")
    public ApiData<ContentSearchEngineStatusView> status() {
        return new ApiData<>(contentSearchIndex.status());
    }

    @PostMapping(value = "/reindex", produces = "application/json")
    public ApiData<ContentSearchEngineStatusView> reindex(
            @RequestParam(defaultValue = "false") boolean full,
            @AuthenticationPrincipal AuthenticatedAccount operator
    ) {
        if (full && (operator == null || !"ADMIN".equalsIgnoreCase(operator.getRole()))) {
            throw new AccessDeniedException("全量索引重建仅限管理员执行");
        }
        ContentSearchEngineStatusView status = contentSearchIndex.synchronize(full);
        if (forumSearchIndex != null) {
            SynonymSnapshot snapshot = contentSearchIndex.currentSynonyms();
            forumSearchIndex.synchronize(full, snapshot.revisionSeq(), snapshot.synonyms());
        }
        return new ApiData<>(status);
    }
}
