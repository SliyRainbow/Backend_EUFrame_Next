package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.forum.application.port.in.ForumBoardUseCase;
import com.eypasoft.euframe.forum.application.port.out.ForumBoardPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumBoardPersistencePort.BoardRecord;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;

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

    @Override
    public FollowStatus toggleFollow(String slug, long userId) {
        BoardRecord board = requireBoard(slug);
        var result = boards.isFollowing(board.id(), userId)
                ? boards.removeFollow(board.id(), userId)
                : boards.addFollow(board.id(), userId);
        return result
                .map(r -> new FollowStatus(r.followed(), r.count()))
                .orElseThrow(() -> new BusinessException(404, "版块不存在"));
    }

    private BoardRecord requireBoard(String slug) {
        String normalized = slug == null ? "" : slug.trim().toLowerCase();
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
