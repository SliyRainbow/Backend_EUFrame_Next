package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.api.query.ContentArticleDetailView;

import com.eypasoft.euframe.content.application.port.out.ArticleRevisionPort;
import com.eypasoft.euframe.content.api.model.ArticleRevisionStatus;

import java.time.Instant;

/**
 * 作者打开编辑器时拿到的作品。
 *
 * @param article         要编辑的这一份：作品有修订稿时是修订稿里的作品（状态、版本、统计仍是作品本身的），否则是作品当前的内容
 * @param rejectionReason 作品被驳回、或被下架退回的原因；其它状态为 null
 * @param revision        修订稿的情况；没有修订稿时为 null
 */
public record EditableContentArticleView(
        ContentArticleDetailView article,
        String rejectionReason,
        RevisionView revision
) {
    /**
     * @param rejectionReason 审核员驳回这次修改的原因，只有驳回时有
     * @param submittedAt     提交审核的时间，没提交过时为 null
     */
    public record RevisionView(
            ArticleRevisionStatus status, String rejectionReason, Instant submittedAt, Instant updatedAt
    ) {
        static RevisionView of(ArticleRevisionPort.StoredRevision revision) {
            return new RevisionView(revision.status(), revision.rejectionReason(), revision.submittedAt(), revision.updatedAt());
        }
    }
}
