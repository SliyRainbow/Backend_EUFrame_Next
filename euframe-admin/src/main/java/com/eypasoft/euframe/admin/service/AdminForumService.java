package com.eypasoft.euframe.admin.service;

import com.eypasoft.euframe.admin.dto.AdminForumDTO;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.forum.application.port.in.ManageForumUseCase;
import com.eypasoft.euframe.forum.application.query.ForumAdministrationView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** 薄委托层：请求 DTO → contract 命令，业务规则全部在论坛模块内。 */
@Service
public class AdminForumService {
    private final ManageForumUseCase forum;

    public AdminForumService(ManageForumUseCase forum) {
        this.forum = forum;
    }

    @Transactional(readOnly = true)
    public List<ForumAdministrationView.Board> listBoards() {
        return forum.listBoards();
    }

    public long createBoard(AdminForumDTO.BoardUpsertRequest request, long operatorId) {
        return forum.createBoard(toBoardCommand(request), operatorId);
    }

    public void updateBoard(long boardId, AdminForumDTO.BoardUpsertRequest request, long operatorId) {
        forum.updateBoard(boardId, toBoardCommand(request), operatorId);
    }

    @Transactional(readOnly = true)
    public PageResult<ForumAdministrationView.TopicItem> listTopics(String status, Long boardId, String keyword,
                                                                    int page, int size) {
        return forum.listTopics(status, boardId, keyword, page, size);
    }

    public void review(long topicId, AdminForumDTO.ReviewRequest request, long operatorId) {
        ManageForumUseCase.ReviewDecision decision = "approve".equalsIgnoreCase(request.getAction())
                ? ManageForumUseCase.ReviewDecision.APPROVE
                : ManageForumUseCase.ReviewDecision.REJECT;
        forum.reviewTopic(topicId, decision, request.getReason(), operatorId);
    }

    public void moderate(long topicId, AdminForumDTO.ModerateRequest request, long operatorId) {
        forum.moderateTopic(topicId, new ManageForumUseCase.TopicModeration(
                request.getPinnedScope(), request.getFeatured(), request.getLocked()), operatorId);
    }

    public void hide(long topicId, String reason, long operatorId) {
        forum.hideTopic(topicId, reason, operatorId);
    }

    public void restore(long topicId, long operatorId) {
        forum.restoreTopic(topicId, operatorId);
    }

    public void delete(long topicId, String reason, long operatorId) {
        forum.deleteTopic(topicId, reason, operatorId);
    }

    public void deleteReply(long replyId, String reason, long operatorId) {
        forum.deleteReply(replyId, reason, operatorId);
    }

    @Transactional(readOnly = true)
    public java.util.List<com.eypasoft.euframe.forum.application.query.ForumAdministrationView.BoardCategory> listCategories() {
        return forum.listBoardCategories();
    }

    public long createCategory(AdminForumDTO.BoardCategoryRequest request, long operatorId) {
        return forum.createBoardCategory(request.getSlug(), request.getName(),
                request.getSort() == null ? 0 : request.getSort(), operatorId);
    }

    public void updateCategory(long id, AdminForumDTO.BoardCategoryRequest request, long operatorId) {
        forum.updateBoardCategory(id, request.getName(), request.getSort() == null ? 0 : request.getSort(), operatorId);
    }

    public void deleteCategory(long id, long operatorId) {
        forum.deleteBoardCategory(id, operatorId);
    }

    private static ManageForumUseCase.BoardUpsert toBoardCommand(AdminForumDTO.BoardUpsertRequest request) {
        return new ManageForumUseCase.BoardUpsert(
                request.getSlug(), request.getName(), request.getDescription(),
                request.getIcon(), request.getSort() == null ? 0 : request.getSort(), request.getStatus(),
                request.getCategoryId(), request.getViewAccess(), request.getPostAccess());
    }
}
