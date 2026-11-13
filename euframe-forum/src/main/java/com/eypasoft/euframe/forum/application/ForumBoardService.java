package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.forum.application.port.in.ForumBoardUseCase;
import com.eypasoft.euframe.forum.application.port.out.ForumBoardPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumBoardPersistencePort.BoardRecord;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.Locale;

@Service
public class ForumBoardService implements ForumBoardUseCase {
    private final ForumBoardPersistencePort boards;

    public ForumBoardService(ForumBoardPersistencePort boards) {
        this.boards = boards;
    }

    @Override
    @Transactional(readOnly = true)
    public List<BoardView> listBoards(Long viewerId) {
        List<BoardRecord> records = boards.listActive();
        Set<Long> followed = viewerId == null || viewerId <= 0
                ? Set.of()
                : boards.findFollowedBoardIds(viewerId, records.stream().map(BoardRecord::id).toList());
        return records.stream()
                .map(board -> toView(board, followed.contains(board.id())))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public BoardView getBoard(String slug, Long viewerId) {
        BoardRecord board = requireBoard(slug);
        boolean followed = viewerId != null && viewerId > 0 && boards.isFollowing(board.id(), viewerId);
        return toView(board, followed);
    }

    /**
     * 关注与取消是两个动词，不提供翻转：翻转要先查再改，页面状态稍一过时（在另一个标签页里取关过）
     * 就会翻错方向，两个并发请求也会同时判定为未关注。存储层的增删本身幂等，关注数按实际增删的行数调整。
     */
    @Override
    public FollowStatus follow(String slug, long userId) {
        return toStatus(boards.addFollow(requireBoard(slug).id(), userId));
    }

    @Override
    public FollowStatus unfollow(String slug, long userId) {
        return toStatus(boards.removeFollow(requireBoard(slug).id(), userId));
    }

    /** 查到版块之后它又被停用：增删语句找不到目标，同样按不存在处理 */
    private static FollowStatus toStatus(Optional<ForumBoardPersistencePort.FollowResult> result) {
        return result
                .map(r -> new FollowStatus(r.followed(), r.count()))
                .orElseThrow(() -> new BusinessException(404, "版块不存在"));
    }

    private BoardRecord requireBoard(String slug) {
        String normalized = slug == null ? "" : slug.trim().toLowerCase(Locale.ROOT);
        return boards.findActiveBySlug(normalized)
                .orElseThrow(() -> new BusinessException(404, "版块不存在"));
    }

    private static BoardView toView(BoardRecord board, boolean followed) {
        return new BoardView(
                String.valueOf(board.id()),
                board.slug(),
                board.name(),
                board.description(),
                board.icon(),
                board.categorySlug() == null ? "" : board.categorySlug(),
                board.categoryName() == null ? "" : board.categoryName(),
                board.viewAccess(),
                board.postAccess(),
                board.topicCount(),
                board.replyCount(),
                board.followCount(),
                followed,
                board.lastActiveAt()
        );
    }
}
