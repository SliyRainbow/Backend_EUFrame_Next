package com.eypasoft.euframe.admin.service;

import com.eypasoft.euframe.admin.dto.AdminForumDTO;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.content.api.ForumImageCatalog;
import com.eypasoft.euframe.content.api.query.MediaAssetCatalogView;
import com.eypasoft.euframe.forum.api.ManageForumUseCase;
import com.eypasoft.euframe.forum.application.query.ForumAdministrationView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** 论坛管理请求映射与跨域查询编排。 */
@Service
public class AdminForumService {
    private final ManageForumUseCase forum;
    private final ForumImageCatalog images;

    public AdminForumService(ManageForumUseCase forum, ForumImageCatalog images) {
        this.forum = forum;
        this.images = images;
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

    @Transactional(readOnly = true)
    public PageResult<ForumAdministrationView.TopicEvent> listTopicHistory(long topicId, int page, int size) {
        return forum.listTopicHistory(topicId, page, size);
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

    public void takeDown(long topicId, String reason, long operatorId) {
        forum.takeDownTopic(topicId, reason, operatorId);
    }

    @Transactional(readOnly = true)
    public MediaAssetCatalogView.Page topicMedia(long topicId, long operatorId, ForumImageCatalog.Scope scope,
                                                 String keyword, String cursor, int size) {
        forum.requireRevisableTopic(topicId);
        return images.listTopicImages(topicId, operatorId, scope, keyword, cursor, size);
    }

    public void revise(long topicId, AdminForumDTO.TopicRevisionRequest request, long operatorId) {
        forum.reviseTopic(topicId, new ManageForumUseCase.TopicRevision(
                request.getTitle(),
                request.getContent(),
                request.getCoverImage(),
                request.getViewAccess(),
                request.getTopic() == null ? "" : request.getTopic(),
                request.getTags() == null ? List.of() : request.getTags(),
                request.getNote()
        ), operatorId);
    }

    public void restore(long topicId, long operatorId) {
        forum.restoreTopic(topicId, operatorId);
    }

    public void delete(long topicId, String reason, long operatorId) {
        forum.deleteTopic(topicId, reason, operatorId);
    }

    @Transactional(readOnly = true)
    public PageResult<ForumAdministrationView.ReplyItem> listReplies(
            String status, Long topicId, Long authorId, String keyword, int page, int size) {
        return forum.listReplies(status, topicId, authorId, keyword, page, size);
    }

    public void highlightReply(long replyId, boolean highlighted, long operatorId) {
        forum.highlightReply(replyId, highlighted, operatorId);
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
