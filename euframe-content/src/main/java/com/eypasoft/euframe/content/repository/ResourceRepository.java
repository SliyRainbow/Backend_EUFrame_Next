package com.eypasoft.euframe.content.repository;

import com.eypasoft.euframe.content.dto.ResourceListDTO;
import com.eypasoft.euframe.content.entity.Resource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 资源内容持久化接口
 * 扩展支持管理端状态查询、用户业务统计以及搜索模块的模糊检索
 */
@Repository
public interface ResourceRepository extends JpaRepository<Resource, Long> {

    /**
     * 根据资源状态进行全局统计
     */
    long countByStatus(Integer status);

    /**
     * 根据资源状态进行分页查询
     */
    Page<Resource> findByStatus(Integer status, Pageable pageable);

    /**
     * 全局标题模糊搜索（不限类型）
     */
    Page<Resource> findByTitleContainingIgnoreCaseAndStatus(String title, Integer status, Pageable pageable);

    /**
     * 按类型及标题模糊搜索
     */
    Page<Resource> findByTypeAndTitleContainingIgnoreCaseAndStatus(String type, String title, Integer status, Pageable pageable);

    /**
     * 分页查询所有已发布的资源 (DTO 投影优化)
     */
    @Query("SELECT new com.eypasoft.euframe.content.dto.ResourceListDTO(" +
            "r.id, r.authorId, r.title, r.coverUrl, r.summary, r.type, r.viewCount, r.likeCount, " +
            "r.price, r.createdAt, u.nickname, u.avatar, r.extraAttrs, r.tags) " +
            "FROM Resource r LEFT JOIN User u ON r.authorId = u.id " +
            "WHERE r.status = 1 AND (:type IS NULL OR r.type = :type) " +
            "ORDER BY r.createdAt DESC, r.id DESC")
    List<ResourceListDTO> findLatestFeedWithAuthor(
            @Param("type") String type,
            Pageable pageable);

    @Query("SELECT new com.eypasoft.euframe.content.dto.ResourceListDTO(" +
            "r.id, r.authorId, r.title, r.coverUrl, r.summary, r.type, r.viewCount, r.likeCount, " +
            "r.price, r.createdAt, u.nickname, u.avatar, r.extraAttrs, r.tags) " +
            "FROM Resource r LEFT JOIN User u ON r.authorId = u.id " +
            "WHERE r.status = 1 AND (:type IS NULL OR r.type = :type) " +
            "AND (r.createdAt < :cursorCreatedAt OR (r.createdAt = :cursorCreatedAt AND r.id < :cursorId)) " +
            "ORDER BY r.createdAt DESC, r.id DESC")
    List<ResourceListDTO> findLatestFeedAfterCursorWithAuthor(
            @Param("type") String type,
            @Param("cursorCreatedAt") LocalDateTime cursorCreatedAt,
            @Param("cursorId") Long cursorId,
            Pageable pageable);

    /**
     * 基于浏览量排序的热门资源分页
     */
    @Query("SELECT new com.eypasoft.euframe.content.dto.ResourceListDTO(" +
            "r.id, r.authorId, r.title, r.coverUrl, r.summary, r.type, r.viewCount, r.likeCount, " +
            "r.price, r.createdAt, u.nickname, u.avatar, r.extraAttrs, r.tags) " +
            "FROM Resource r LEFT JOIN User u ON r.authorId = u.id " +
            "WHERE r.status = 1 AND (:type IS NULL OR r.type = :type) " +
            "ORDER BY r.viewCount DESC, r.id DESC")
    List<ResourceListDTO> findPopularFeedWithAuthor(
            @Param("type") String type,
            Pageable pageable);

    @Query("SELECT new com.eypasoft.euframe.content.dto.ResourceListDTO(" +
            "r.id, r.authorId, r.title, r.coverUrl, r.summary, r.type, r.viewCount, r.likeCount, " +
            "r.price, r.createdAt, u.nickname, u.avatar, r.extraAttrs, r.tags) " +
            "FROM Resource r LEFT JOIN User u ON r.authorId = u.id " +
            "WHERE r.status = 1 AND (:type IS NULL OR r.type = :type) " +
            "AND (r.viewCount < :cursorViewCount OR (r.viewCount = :cursorViewCount AND r.id < :cursorId)) " +
            "ORDER BY r.viewCount DESC, r.id DESC")
    List<ResourceListDTO> findPopularFeedAfterCursorWithAuthor(
            @Param("type") String type,
            @Param("cursorViewCount") Integer cursorViewCount,
            @Param("cursorId") Long cursorId,
            Pageable pageable);

    long countByAuthorIdAndTypeAndStatus(Long authorId, String type, Integer status);

    long countByAuthorIdAndStatus(Long authorId, Integer status);

    @Query("SELECT COALESCE(SUM(r.likeCount), 0) FROM Resource r WHERE r.authorId = :authorId")
    long countTotalLikesByAuthorId(@Param("authorId") Long authorId);

    @Query("SELECT COUNT(f) FROM ResourceFavorite f WHERE f.userId = :userId")
    long countFavoritesByUserId(@Param("userId") Long userId);

    Page<Resource> findByAuthorIdAndStatusOrderByCreatedAtDesc(Long authorId, Integer status, Pageable pageable);

    Page<Resource> findByAuthorIdAndTypeAndStatusOrderByCreatedAtDesc(Long authorId, String type, Integer status, Pageable pageable);

    @Query("SELECT r FROM Resource r JOIN ResourceFavorite f ON r.id = f.resourceId " +
            "WHERE f.userId = :userId AND r.status = 1 ORDER BY f.createTime DESC")
    Page<Resource> findUserFavoritesPage(@Param("userId") Long userId, Pageable pageable);

    @Query(value = "SELECT r.* FROM tb_resource r WHERE r.status = 1 AND (:type IS NULL OR r.type = :type) ORDER BY RANDOM() LIMIT :size", nativeQuery = true)
    List<Resource> findRandomResources(@Param("type") String type, @Param("size") int size);
}