package com.eypasoft.euframe.content.service;

import com.eypasoft.euframe.content.dto.*;
import com.eypasoft.euframe.content.entity.*;
import com.eypasoft.euframe.content.repository.*;
import com.eypasoft.euframe.user.entity.User;
import com.eypasoft.euframe.user.service.IUserService;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 资源业务核心服务类 (修复版 - 修正 Getter 方法名)
 */
@Service
public class ResourceService {

    @Autowired
    private ResourceRepository resourceRepository;
    @Autowired
    private ResourceFileRepository resourceFileRepository;
    @Autowired
    private ResourceLikeRepository likeRepository;
    @Autowired
    private ResourceFavoriteRepository favoriteRepository;
    @Autowired
    private CommentRepository commentRepository;
    @Autowired
    private CommentLikeRepository commentLikeRepository;
    @Autowired
    private IUserService userService;
    @Autowired
    private ResourceInteractionService interactionService;
    /**
     * 跨模块注入：作者卡片需要展示作者的视频数 / 关注数 / 粉丝数 / 当前用户是否已关注 ta，
     * 都要从 user 模块的 follow 表查。两个 Maven 模块在同一个 Spring 应用上下文里，
     * @Autowired 直接拿到 bean 是合法的（content 已经依赖 user JAR）。
     */
    @Autowired
    private com.eypasoft.euframe.user.repository.UserFollowRepository userFollowRepository;

    private static final int DEFAULT_FEED_SIZE = 20;
    private static final int MAX_FEED_SIZE = 50;
    private static final String SORT_POPULAR = "popular";

    /**
     * 获取随机资源（用于首页推荐位换一换）
     */
    public List<Resource> getRandomResources(String type, int size) {
        return resourceRepository.findRandomResources(normalizeResourceType(type), normalizeSize(size));
    }

    public CursorPageDTO<ResourceListDTO> getResourceFeed(String type, String sort, String cursor, int size) {
        int normalizedSize = normalizeSize(size);
        String normalizedType = normalizeResourceType(type);
        String normalizedSort = normalizeSort(sort);
        CursorState cursorState = decodeCursor(cursor, normalizedSort);
        Pageable pageable = PageRequest.of(0, normalizedSize + 1);
        List<ResourceListDTO> resources;

        if (SORT_POPULAR.equals(normalizedSort)) {
            resources = cursorState.hasCursor()
                    ? resourceRepository.findPopularFeedAfterCursorWithAuthor(
                    normalizedType,
                    cursorState.viewCount(),
                    cursorState.id(),
                    pageable)
                    : resourceRepository.findPopularFeedWithAuthor(normalizedType, pageable);
        } else {
            resources = cursorState.hasCursor()
                    ? resourceRepository.findLatestFeedAfterCursorWithAuthor(
                    normalizedType,
                    cursorState.createdAt(),
                    cursorState.id(),
                    pageable)
                    : resourceRepository.findLatestFeedWithAuthor(normalizedType, pageable);
        }

        boolean hasMore = resources.size() > normalizedSize;
        List<ResourceListDTO> items = hasMore
                ? new ArrayList<>(resources.subList(0, normalizedSize))
                : new ArrayList<>(resources);
        String nextCursor = hasMore && !items.isEmpty()
                ? encodeCursor(normalizedSort, items.get(items.size() - 1))
                : null;

        return new CursorPageDTO<>(items, nextCursor, hasMore, normalizedSize);
    }

    private int normalizeSize(int size) {
        if (size < 1) return DEFAULT_FEED_SIZE;
        return Math.min(size, MAX_FEED_SIZE);
    }

    private String normalizeSort(String sort) {
        if (sort == null || sort.isBlank()) return "latest";
        String value = sort.trim().toLowerCase(Locale.ROOT);
        return SORT_POPULAR.equals(value) || "hot".equals(value) ? SORT_POPULAR : "latest";
    }

    private String normalizeResourceType(String type) {
        if (type == null || type.isBlank() || "all".equalsIgnoreCase(type)) return null;
        String value = type.trim().toLowerCase(Locale.ROOT);
        return switch (value) {
            case "video" -> "VIDEO";
            case "music" -> "MUSIC";
            case "literature", "article", "articles" -> "LITERATURE";
            case "gallery", "galleries", "image", "images", "picture", "pictures" -> "GALLERY";
            case "game", "games" -> "GAME";
            case "post", "posts", "community" -> "POST";
            default -> value.toUpperCase(Locale.ROOT);
        };
    }

    private String encodeCursor(String sort, ResourceListDTO resource) {
        String createdAt = resource.getCreatedAt() == null ? "" : resource.getCreatedAt().toString();
        String id = resource.getId() == null ? "" : resource.getId().toString();
        String viewCount = resource.getViewCount() == null ? "" : resource.getViewCount().toString();
        String payload = String.join("|", sort, createdAt, id, viewCount);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    }

    private CursorState decodeCursor(String cursor, String expectedSort) {
        if (cursor == null || cursor.isBlank()) return new CursorState(null, null, null);
        try {
            String payload = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            String[] parts = payload.split("\\|", -1);
            if (parts.length != 4) return new CursorState(null, null, null);
            if (!expectedSort.equals(parts[0])) return new CursorState(null, null, null);
            LocalDateTime createdAt = parts[1].isBlank() ? null : LocalDateTime.parse(parts[1]);
            Long id = parts[2].isBlank() ? null : Long.valueOf(parts[2]);
            Integer viewCount = parts[3].isBlank() ? null : Integer.valueOf(parts[3]);
            if (id == null) return new CursorState(null, null, null);
            return new CursorState(createdAt, id, viewCount);
        } catch (IllegalArgumentException | DateTimeException e) {
            return new CursorState(null, null, null);
        }
    }

    private record CursorState(LocalDateTime createdAt, Long id, Integer viewCount) {
        boolean hasCursor() {
            return id != null && (createdAt != null || viewCount != null);
        }
    }

    // ================== 2. 详情装配与状态检索 ==================

    /**
     * 高性能详情检索：一次性关联文件列表与作者镜像数据
     *
     * 缓存：3 分钟 TTL，key 拼上 currentUserId 防止"已登录视角的点赞收藏状态"被匿名访客看到。
     * 资源审核 / 删除 / 更新时建议主动 @CacheEvict（暂未做：管理后台 update 频率低，等到
     * TTL 自然失效可接受）。
     */
    @org.springframework.cache.annotation.Cacheable(
            cacheNames = "resource-detail",
            key = "#id + ':' + (#currentUserId != null ? #currentUserId : 0)",
            unless = "#result == null"
    )
    public ResourceDetailDTO getResourceDetail(Long id, Long currentUserId) {
        Optional<Resource> resourceOpt = resourceRepository.findById(id);
        if (resourceOpt.isEmpty()) return null;

        Resource resource = resourceOpt.get();
        // 状态可见性：
        //   status == 1（已发布）  → 任何人可见
        //   其它（0 待审 / 2 驳回 / 草稿等） → 仅作者本人或管理员可见
        // 之前直接 status != 1 就 return null，但这等价于"对外完全屏蔽"，作者点开
        // 自己的待审稿件也看不到。这里改成 owner-aware 判定，关掉了 IDOR 同时保留作者预览。
        if (resource.getStatus() == null || resource.getStatus() != 1) {
            if (currentUserId == null || !currentUserId.equals(resource.getAuthorId())) {
                return null;
            }
        }
        ResourceDetailDTO dto = new ResourceDetailDTO();
        dto.setResource(resource);
        dto.setFiles(resourceFileRepository.findByResourceId(id));

        User authorUser = userService.getById(resource.getAuthorId());
        if(authorUser != null) {
            ResourceDetailDTO.AuthorInfo authorInfo = new ResourceDetailDTO.AuthorInfo();
            authorInfo.setId(authorUser.getId());
            authorInfo.setNickname(authorUser.getNickname());
            authorInfo.setAvatar(authorUser.getAvatar());
            authorInfo.setUsername(authorUser.getUsername());
            // 之前缺的几块：bio / banner / level / 是否已关注 / 视频数 / 关注数 / 粉丝数。
            // 前端原来从 extraAttrs 取这几个字段——后端从未填进 extraAttrs，所以前端拿到全是 0。
            authorInfo.setBio(authorUser.getBio());
            authorInfo.setBanner(authorUser.getBanner());
            authorInfo.setLevel(authorUser.getLevel());
            // isFollowing：当前登录用户是否已关注作者。匿名访问 / 自己看自己 都返 false。
            boolean isFollowing = currentUserId != null
                    && !currentUserId.equals(authorUser.getId())
                    && userFollowRepository.existsByFollowerIdAndFollowingId(currentUserId, authorUser.getId());
            authorInfo.setIsFollowing(isFollowing);
            authorInfo.setVideoCount(resourceRepository.countByAuthorIdAndTypeAndStatus(authorUser.getId(), "VIDEO", 1));
            authorInfo.setFollowerCount(userFollowRepository.countByFollowingId(authorUser.getId()));
            authorInfo.setFollowingCount(userFollowRepository.countByFollowerId(authorUser.getId()));
            dto.setAuthor(authorInfo);
        }

        // 当前登录用户对资源的交互快照——之前前端要单独再请求 /status 端点拿，
        // 详情页一进来要发两次请求；合到 detail 里一次拿全。
        if (currentUserId != null) {
            dto.setLiked(likeRepository.existsByUserIdAndResourceId(currentUserId, id));
            dto.setCollected(favoriteRepository.existsByUserIdAndResourceId(currentUserId, id));
        }
        // 评论数：前端头部"评论 N"徽标用，跟点赞数 likeCount 同地位
        dto.setCommentCount(commentRepository.countByResourceId(id));
        // 收藏数：操作栏收藏按钮的计数。Resource 实体没落 favoriteCount 字段，按需聚合查询
        dto.setFavoriteCount(favoriteRepository.countByResourceId(id));

        return dto;
    }

    /**
     * 检索当前登录用户对资源的交互快照
     */
    public Map<String, Boolean> getUserResourceStatus(Long userId, Long resourceId) {
        return Map.of(
                "liked", likeRepository.existsByUserIdAndResourceId(userId, resourceId),
                "collected", favoriteRepository.existsByUserIdAndResourceId(userId, resourceId)
        );
    }

    // ================== 3. 社交交互业务逻辑 ==================

    /**
     * 切换资源点赞状态。
     * 核心逻辑下沉到 {@link ResourceInteractionService#toggleLike}，本方法保留为外观入口
     * 兼容上游 Controller / 测试。后续若需 cache evict、风控等横切，可在本层加。
     */
    public boolean toggleLike(Long userId, Long resourceId) {
        return interactionService.toggleLike(userId, resourceId);
    }

    /**
     * 切换资源收藏状态。逻辑见 {@link ResourceInteractionService#toggleFavorite}。
     */
    public boolean toggleFavorite(Long userId, Long resourceId) {
        return interactionService.toggleFavorite(userId, resourceId);
    }

    /**
     * 评论列表分页：用根评论分页（每页 20）+ 批量挂载子评论，避免一次性拉所有评论拖爆响应。
     *
     * 与原 getCommentsByResourceId(id, uid) 的差异：
     *   - 旧版：findByResourceIdOrderByCreateTimeDesc 全量返回所有评论（含子评论），评论几百条
     *     就会一次返回几百 KB；
     *   - 新版：先 findByResourceIdAndParentIdIsNull(Pageable) 只拿当前页的根评论；再 findByParentIdIn
     *     一次性拿这批根评论的所有子评论，挂到 children 字段；翻页稳定，不会被新插入的评论打乱。
     *
     * 返回 Spring Data Page，前端按 page/totalPages/totalElements 自己决定"加载更多"按钮。
     */
    public Page<Comment> getCommentsPage(Long resourceId, Long currentUserId, int page, int size) {
        Pageable pageable = PageRequest.of(Math.max(0, page - 1), Math.min(Math.max(1, size), 50));
        Page<Comment> rootPage = commentRepository.findByResourceIdAndParentIdIsNullOrderByCreateTimeDesc(resourceId, pageable);
        if (rootPage.isEmpty()) return rootPage;

        List<Comment> roots = rootPage.getContent();
        // 一次性拉本页所有根评论的子评论，避免对每条根评论都查一次（N+1）
        List<Long> rootIds = roots.stream().map(Comment::getId).collect(Collectors.toList());
        List<Comment> children = commentRepository.findByParentIdInOrderByCreateTimeAsc(rootIds);

        // 把所有要展示的用户 id 收集起来批量查（评论作者 + 被回复的用户）
        Set<Long> uids = new HashSet<>();
        for (Comment c : roots) uids.add(c.getUserId());
        for (Comment c : children) {
            uids.add(c.getUserId());
            if (c.getReplyToUserId() != null) uids.add(c.getReplyToUserId());
        }

        Map<Long, User> userMap = new HashMap<>();
        uids.forEach(uid -> { User u = userService.getById(uid); if (u != null) userMap.put(uid, u); });

        // 当前用户对哪些评论点过赞——批量查一次，分别挂到根 + 子评论上
        Set<Long> likedIds = new HashSet<>();
        if (currentUserId != null) {
            List<Long> allCommentIds = new ArrayList<>(rootIds.size() + children.size());
            allCommentIds.addAll(rootIds);
            children.forEach(c -> allCommentIds.add(c.getId()));
            List<CommentLike> likes = commentLikeRepository.findByUserIdAndCommentIdIn(currentUserId, allCommentIds);
            likes.forEach(l -> likedIds.add(l.getCommentId()));
        }

        // 给每条评论填 user / replyToUser / isLiked
        for (Comment c : roots) {
            c.setUser(userMap.get(c.getUserId()));
            c.setIsLiked(likedIds.contains(c.getId()));
        }
        for (Comment c : children) {
            c.setUser(userMap.get(c.getUserId()));
            if (c.getReplyToUserId() != null) c.setReplyToUser(userMap.get(c.getReplyToUserId()));
            c.setIsLiked(likedIds.contains(c.getId()));
        }

        // 按 parentId 分组挂到对应根评论上
        Map<Long, List<Comment>> childrenByParent = children.stream()
                .collect(Collectors.groupingBy(Comment::getParentId));
        for (Comment root : roots) {
            root.setChildren(childrenByParent.getOrDefault(root.getId(), Collections.emptyList()));
        }

        return rootPage;
    }

    /**
     * 旧 API 的 wrapper：保留给详情页首屏一次性拿评论列表用，等价于 page=1, size=20。
     * 不要再用全量加载——评论几百条就会一次返回几百 KB。
     */
    public List<Comment> getCommentsByResourceId(Long resourceId, Long currentUserId) {
        return getCommentsPage(resourceId, currentUserId, 1, 20).getContent();
    }

    @Transactional
    public Comment addComment(Long userId, Long resId, String content, Long pid, Long replyUid) {
        // 委托：HTML 转义、entity 装配在 ResourceInteractionService 里完成。
        return interactionService.addComment(userId, resId, content, pid, replyUid);
    }

    /** facade：评论点赞 toggle，业务在 ResourceInteractionService */
    public boolean toggleCommentLike(Long userId, Long commentId) {
        return interactionService.toggleCommentLike(userId, commentId);
    }

    // ================== 4. 个人主页与发布业务 ==================

    /**
     * 分页检索用户发布的资源列表
     */
    public Page<Resource> getUserResourcesPage(Long userId, String type, int page, int size) {
        Pageable pageable = PageRequest.of(page - 1, size);
        Integer publishedStatus = 1;

        if (type == null || type.isEmpty() || "null".equals(type) || "all".equalsIgnoreCase(type)) {
            return resourceRepository.findByAuthorIdAndStatusOrderByCreatedAtDesc(userId, publishedStatus, pageable);
        }

        String targetType = type.toUpperCase();
        if ("ARTICLES".equals(targetType) || "LITERATURE".equals(targetType)) targetType = "LITERATURE";

        return resourceRepository.findByAuthorIdAndTypeAndStatusOrderByCreatedAtDesc(userId, targetType, publishedStatus, pageable);
    }

    /**
     * 分页检索用户收藏的资源列表
     */
    public Page<Resource> getUserFavoriteResourcesPage(Long userId, int page, int size) {
        Pageable pageable = PageRequest.of(page - 1, size);
        return resourceRepository.findUserFavoritesPage(userId, pageable);
    }

    /**
     * 分页检索用户发布的评论列表
     */
    public Page<Map<String, Object>> getUserCommentsPage(Long userId, int page, int size) {
        Pageable pageable = PageRequest.of(page - 1, size);

        // 1. 获取原始评论分页数据
        Page<Comment> commentPage = commentRepository.findByUserIdOrderByCreateTimeDesc(userId, pageable);

        // 2. 提取评论关联的所有 Resource ID
        Set<Long> resourceIds = commentPage.getContent().stream()
                .map(Comment::getResourceId)
                .collect(Collectors.toSet());

        // 3. 批量查询资源信息
        Map<Long, Resource> resourceMap = new HashMap<>();
        if (!resourceIds.isEmpty()) {
            List<Resource> resources = resourceRepository.findAllById(resourceIds);
            resourceMap = resources.stream().collect(Collectors.toMap(Resource::getId, r -> r));
        }

        // 4. 数据转换
        Map<Long, Resource> finalResourceMap = resourceMap;
        return commentPage.map(comment -> {
            Map<String, Object> map = new HashMap<>();
            map.put("id", comment.getId());
            map.put("content", comment.getContent());
            map.put("createTime", comment.getCreateTime());
            map.put("resourceId", comment.getResourceId());

            Resource res = finalResourceMap.get(comment.getResourceId());
            if (res != null) {
                map.put("resourceTitle", res.getTitle());
                map.put("resourceType", res.getType());
                // 【修复】Resource类中字段名为 coverUrl，所以 Getter 为 getCoverUrl()
                map.put("resourceCover", res.getCoverUrl());
            } else {
                map.put("resourceTitle", "该内容已被删除");
                map.put("resourceType", "UNKNOWN");
            }
            return map;
        });
    }

    /**
     * 发布新资源
     */
    @Transactional
    public Long publishResource(ResourcePublishDTO dto, Long authorId) {
        Resource resource = new Resource();
        BeanUtils.copyProperties(dto, resource);
        resource.setAuthorId(authorId);
        resource.setLikeCount(0);
        resource.setViewCount(0);
        resource.setStatus(1);

        if(resource.getTags() == null) resource.setTags(new ArrayList<>());
        if(resource.getPrice() == null) resource.setPrice(BigDecimal.ZERO);

        return resourceRepository.save(resource).getId();
    }
}
