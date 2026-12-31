package com.eypasoft.euframe.config;

import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.tags.Tag;
import org.springframework.http.HttpMethod;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 开放 API 业务域分组与操作摘要元数据目录。
 *
 * <p>集中维护对外 {@code public-v1.openapi.json} 的领域分类与中文摘要，既避免把展示层文档注解侵入到
 * 各六边形业务模块的控制器与领域层，也保证站内可视化接口文档与外部工具（Apifox / Postman）导入拥有统一的业务语义。</p>
 */
final class OpenApiReferenceMetadata {

    record DomainGroup(String key, String title, String description) {
        Tag toOpenApiTag() {
            Tag tag = new Tag().name(title).description(description);
            tag.addExtension("x-domain", key);
            return tag;
        }
    }

    static final List<DomainGroup> DOMAINS = List.of(
            new DomainGroup("oauth", "认证与授权协议", "OAuth 2.0 授权码（PKCE）令牌签发、轮换续期、主动吊销及实时连接握手票据。"),
            new DomainGroup("content", "内容作品与创作", "视频、音乐、图集、文学、游戏五大分区内容流、分类词条、作品与章节详情及创作者投稿管理。"),
            new DomainGroup("interaction", "互动评论与收藏", "作品点赞、评论与楼中楼回复列表、个人默认收藏夹及公开收藏内容查询。"),
            new DomainGroup("discovery", "推荐流、动态与搜索", "个性化推荐与负反馈调节、兴趣偏好、关注创作者动态流及全站多维搜索。"),
            new DomainGroup("forum", "社区论坛与版务", "论坛版块、主题帖、投票与评分、回帖互动、话题收藏及版主自治工作台。"),
            new DomainGroup("media", "媒体资源与分片上传", "受保护媒体与附件预览/下载直连许可、大文件分片上传会话及个人素材库管理。"),
            new DomainGroup("account", "用户资料、钱包与装扮", "公开用户主页、关注关系、个人资料与隐私、浏览足迹、钱包流水、通行证、签到成长与个性装扮。"),
            new DomainGroup("messages", "站内私信与系统通知", "私信会话列表、聊天历史、已读回执与系统通知状态同步。"),
            new DomainGroup("commerce", "周边商城与买家订单", "商城公开橱窗、商品评价、购物车、收货地址、幂等结算、买家订单支付与售后维权。"),
            new DomainGroup("merchant", "商户入驻与店铺履约", "商户入驻申请、店铺配置、商品与规格库存、促销活动、订单发货、售后处理及结算提现。"),
            new DomainGroup("system", "站点配置、文档与治理", "站点公开基础设置、媒体跨域源配置、用户帮助文档目录及违规内容举报。")
    );

    private static final Map<String, DomainGroup> DOMAIN_BY_KEY = Map.ofEntries(
            DOMAINS.stream().map(group -> Map.entry(group.key(), group)).toArray(Map.Entry[]::new)
    );

    private static final Map<String, String> SUMMARIES = Map.ofEntries(
            // 1. 认证与授权协议
            Map.entry("POST /api/oauth/token", "签发或轮换刷新 OAuth 2.0 访问令牌"),
            Map.entry("POST /api/oauth/revoke", "吊销 OAuth 2.0 刷新令牌并终止授权会话"),
            Map.entry("POST /api/v1/auth/socket/ticket", "签发 WebSocket / STOMP 一次性实时连接握手票据"),
            Map.entry("GET /api/v1/auth/sessions", "查询当前用户所有活跃的交互式登录会话"),
            Map.entry("DELETE /api/v1/auth/sessions/{sessionId}", "注销并撤销当前用户指定的单个活跃登录会话"),
            Map.entry("DELETE /api/v1/auth/sessions/others", "注销除当前设备外的所有其他活跃登录会话"),

            // 2. 内容作品与创作
            Map.entry("GET /api/v1/content/feed", "分页查询分区作品内容流"),
            Map.entry("GET /api/v1/content/taxonomy", "获取五大分区多维分类词条目录"),
            Map.entry("POST /api/v1/content/articles", "创建新作品稿件（支持幂等键）"),
            Map.entry("GET /api/v1/content/articles/{articleId}", "获取已发布作品完整详情"),
            Map.entry("PUT /api/v1/content/articles/{articleId}", "更新作品稿件或提交修订版本"),
            Map.entry("DELETE /api/v1/content/articles/{articleId}", "删除本人作品稿件"),
            Map.entry("GET /api/v1/content/articles/{articleId}/edit", "获取创作者编辑态作品详情"),
            Map.entry("DELETE /api/v1/content/articles/{articleId}/revision", "放弃作品尚未发布的修订草稿"),
            Map.entry("GET /api/v1/content/articles/{articleId}/chapters/{chapterId}", "读取文学作品单章正文内容"),
            Map.entry("GET /api/v1/content/articles/{articleId}/chapters/{chapterId}/edit", "获取创作者编辑态文学单章详情"),
            Map.entry("GET /api/v1/content/articles/{articleId}/reading/progress", "获取当前用户对文学作品的阅读进度"),
            Map.entry("PUT /api/v1/content/articles/{articleId}/reading/progress", "保存当前用户对文学作品的阅读进度"),
            Map.entry("GET /api/v1/content/articles/{articleId}/export", "导出并下载文学作品电子书文件"),
            Map.entry("GET /api/v1/content/authors/{authorId}/articles", "分页查询指定创作者的公开作品列表"),
            Map.entry("GET /api/v1/content/authors/me/articles", "分页查询当前登录用户的投稿作品列表"),
            Map.entry("GET /api/v1/content/creator/dashboard", "获取创作者中心数据概览"),
            Map.entry("GET /api/v1/content/creator/works", "分页查询创作者稿件管理列表"),
            Map.entry("POST /api/v1/content/creator/works/batch/delete", "批量删除创作者本人作品稿件"),
            Map.entry("POST /api/v1/content/creator/works/batch/status", "批量变更创作者本人作品状态"),
            Map.entry("GET /api/v1/content/games/links/{linkId}", "获取游戏作品外部下载链接与提取码"),
            Map.entry("GET /api/v1/content/videos/episodes/{episodeId}/danmaku", "获取视频分集历史弹幕列表"),
            Map.entry("GET /api/v1/content/videos/episodes/{episodeId}/watching", "查询视频分集当前在线观看人数"),

            // 3. 互动评论与收藏
            Map.entry("GET /api/v1/interaction/articles/{articleId}/status", "查询当前用户对作品的点赞等互动状态"),
            Map.entry("PUT /api/v1/interaction/articles/{articleId}/reactions/like", "为指定作品点赞"),
            Map.entry("DELETE /api/v1/interaction/articles/{articleId}/reactions/like", "取消对指定作品的点赞"),
            Map.entry("GET /api/v1/interaction/articles/{articleId}/comments", "分页获取作品根评论及热评列表"),
            Map.entry("POST /api/v1/interaction/articles/{articleId}/comments", "在作品下发表评论或楼中楼回复"),
            Map.entry("PATCH /api/v1/interaction/articles/{articleId}/comments/{commentId}", "编辑本人在作品下发表的评论"),
            Map.entry("DELETE /api/v1/interaction/articles/{articleId}/comments/{commentId}", "删除本人在作品下发表的评论"),
            Map.entry("PUT /api/v1/interaction/articles/{articleId}/comments/{commentId}/pin", "作品作者置顶指定根评论"),
            Map.entry("DELETE /api/v1/interaction/articles/{articleId}/comments/{commentId}/pin", "作品作者取消置顶评论"),
            Map.entry("GET /api/v1/interaction/articles/{articleId}/comments/{rootId}/replies", "分页展开指定根评论下的楼中楼回复"),
            Map.entry("GET /api/v1/interaction/articles/{articleId}/comments/{commentId}/thread", "定位单条评论及其所属对话上下文"),
            Map.entry("PUT /api/v1/interaction/articles/{articleId}/comments/{commentId}/reactions/like", "为作品评论点赞"),
            Map.entry("DELETE /api/v1/interaction/articles/{articleId}/comments/{commentId}/reactions/like", "取消对作品评论的点赞"),
            Map.entry("GET /api/v1/interaction/users/{userId}/comments", "分页查询用户公开发表的历史评论"),
            Map.entry("GET /api/v1/collections", "查询当前用户的全部收藏夹列表"),
            Map.entry("POST /api/v1/collections", "创建个人自定义收藏夹"),
            Map.entry("PATCH /api/v1/collections/{collectionId}", "更新个人收藏夹名称、简介或可见范围"),
            Map.entry("DELETE /api/v1/collections/{collectionId}", "删除个人自定义收藏夹"),
            Map.entry("PUT /api/v1/collections/{collectionId}/articles/{articleId}", "将作品加入指定个人收藏夹"),
            Map.entry("DELETE /api/v1/collections/{collectionId}/articles/{articleId}", "将作品移出指定个人收藏夹"),
            Map.entry("GET /api/v1/collections/articles/{articleId}", "查询作品在当前用户各收藏夹中的归属列表"),
            Map.entry("GET /api/v1/collections/articles/{articleId}/status", "查询作品在当前用户默认收藏夹中的收藏状态"),
            Map.entry("PUT /api/v1/collections/default/articles/{articleId}", "将作品加入个人默认收藏夹"),
            Map.entry("DELETE /api/v1/collections/default/articles/{articleId}", "将作品移出个人默认收藏夹"),
            Map.entry("GET /api/v1/collections/default/settings", "获取个人默认收藏夹公开性设置"),
            Map.entry("PUT /api/v1/collections/default/settings", "更新个人默认收藏夹公开性设置"),
            Map.entry("GET /api/v1/collections/users/{ownerId}/articles", "分页查询指定用户的公开收藏作品列表"),
            Map.entry("GET /api/v1/users/{userId}/collections", "查询指定用户的公开收藏夹列表（本人可查看全部收藏夹）"),

            // 4. 推荐流、动态与搜索
            Map.entry("GET /api/v1/recommendations", "获取首页个性化推荐或热度精选内容流"),
            Map.entry("POST /api/v1/recommendations/exposures", "上报推荐卡片曝光记录用于去重轮换"),
            Map.entry("GET /api/v1/recommendations/related/{articleId}", "获取指定作品的相似关联推荐列表"),
            Map.entry("GET /api/v1/recommendations/targets/{articleId}", "获取推荐卡片负反馈可选屏蔽目标"),
            Map.entry("GET /api/v1/recommendations/profile", "查看当前用户的推荐兴趣画像解释"),
            Map.entry("GET /api/v1/recommendations/interests", "获取可选兴趣标签与个人已声明偏好"),
            Map.entry("PUT /api/v1/recommendations/interests", "保存个人声明的推荐兴趣标签"),
            Map.entry("PUT /api/v1/recommendations/interests/onboarding", "跳过首次兴趣引导设置"),
            Map.entry("DELETE /api/v1/recommendations/interests/{tagId}", "移除单个已声明的兴趣标签"),
            Map.entry("GET /api/v1/recommendations/privacy", "获取个性化推荐隐私开关配置"),
            Map.entry("PUT /api/v1/recommendations/privacy", "更新个性化推荐隐私开关配置"),
            Map.entry("GET /api/v1/recommendations/feedback/articles", "分页查询已标记不感兴趣的作品列表"),
            Map.entry("DELETE /api/v1/recommendations/feedback/articles", "清空全部不感兴趣作品屏蔽记录"),
            Map.entry("PUT /api/v1/recommendations/feedback/articles/{articleId}", "标记对指定作品不感兴趣"),
            Map.entry("DELETE /api/v1/recommendations/feedback/articles/{articleId}", "撤销对指定作品的不感兴趣标记"),
            Map.entry("GET /api/v1/recommendations/feedback/authors", "查询推荐流中已屏蔽的创作者列表"),
            Map.entry("PUT /api/v1/recommendations/feedback/authors/{authorId}", "在推荐流中减少或屏蔽指定创作者"),
            Map.entry("DELETE /api/v1/recommendations/feedback/authors/{authorId}", "解除推荐流对指定创作者的屏蔽"),
            Map.entry("GET /api/v1/recommendations/feedback/tags", "查询推荐流中已屏蔽的标签列表"),
            Map.entry("PUT /api/v1/recommendations/feedback/tags/{tagId}", "在推荐流中屏蔽指定标签内容"),
            Map.entry("DELETE /api/v1/recommendations/feedback/tags/{tagId}", "解除推荐流对指定标签的屏蔽"),
            Map.entry("GET /api/v1/feed/following", "获取已关注创作者的最新作品动态流"),
            Map.entry("GET /api/v1/feed/following/suggestions", "获取值得关注的活跃创作者推荐列表"),
            Map.entry("GET /api/v1/search/overview", "获取搜索热词与搜索发现概览"),
            Map.entry("GET /api/v1/search/suggest", "获取搜索框实时联想补全建议"),
            Map.entry("GET /api/v1/search/trending", "获取当前分级可见的热门搜索词列表"),
            Map.entry("GET /api/v1/search/result", "执行跨作品、社区话题与用户的综合检索"),

            // 5. 社区论坛与版务
            Map.entry("GET /api/v1/forum/boards", "获取社区论坛全部版块与分区目录"),
            Map.entry("GET /api/v1/forum/boards/{slug}", "获取指定论坛版块详情与发帖规则"),
            Map.entry("PUT /api/v1/forum/boards/{slug}/follow", "关注指定论坛版块"),
            Map.entry("DELETE /api/v1/forum/boards/{slug}/follow", "取消关注指定论坛版块"),
            Map.entry("GET /api/v1/forum/highlights", "获取论坛首页精选导读话题列表"),
            Map.entry("GET /api/v1/forum/subjects", "检索或发现论坛关联专题"),
            Map.entry("GET /api/v1/forum/subjects/{id}", "获取指定论坛专题详情"),
            Map.entry("GET /api/v1/forum/topics", "分页查询论坛主题帖列表"),
            Map.entry("POST /api/v1/forum/topics", "发布新论坛主题帖或保存草稿"),
            Map.entry("GET /api/v1/forum/topics/mine", "分页查询当前用户的论坛主题帖与草稿"),
            Map.entry("GET /api/v1/forum/topics/favorites", "分页查询当前用户收藏的论坛主题帖"),
            Map.entry("GET /api/v1/forum/topics/{topicId}", "获取论坛主题帖完整详情与投票状态"),
            Map.entry("PUT /api/v1/forum/topics/{topicId}", "编辑论坛主题帖内容"),
            Map.entry("DELETE /api/v1/forum/topics/{topicId}", "删除本人发布的论坛主题帖"),
            Map.entry("POST /api/v1/forum/topics/{topicId}/publish", "将论坛草稿帖正式发布上线"),
            Map.entry("GET /api/v1/forum/topics/{topicId}/related", "获取相关论坛主题帖推荐"),
            Map.entry("POST /api/v1/forum/topics/{topicId}/poll/votes", "参与论坛主题帖投票"),
            Map.entry("POST /api/v1/forum/topics/{topicId}/score", "为论坛主题帖评分"),
            Map.entry("POST /api/v1/forum/topics/{topicId}/accept/{replyId}", "提问帖楼主采纳最佳回答"),
            Map.entry("GET /api/v1/forum/topics/{topicId}/replies", "分页获取论坛主题帖回帖列表"),
            Map.entry("POST /api/v1/forum/topics/{topicId}/replies", "发表论坛回帖或楼中楼回复"),
            Map.entry("PATCH /api/v1/forum/topics/{topicId}/replies/{replyId}", "编辑本人发表的论坛回帖"),
            Map.entry("DELETE /api/v1/forum/topics/{topicId}/replies/{replyId}", "删除本人发表的论坛回帖"),
            Map.entry("GET /api/v1/forum/topics/{topicId}/replies/{replyId}/children", "分页展开回帖下的剩余楼中楼回复"),
            Map.entry("PUT /api/v1/forum/topics/{topicId}/replies/{replyId}/reactions/like", "为论坛回帖点赞"),
            Map.entry("DELETE /api/v1/forum/topics/{topicId}/replies/{replyId}/reactions/like", "取消对论坛回帖的点赞"),
            Map.entry("GET /api/v1/forum/users/{userId}/topics", "分页查询指定用户公开发布的论坛帖子"),
            Map.entry("GET /api/v1/forum/users/{userId}/score", "查询指定用户在论坛获得的评分统计"),
            Map.entry("PUT /api/v1/me/favorites/topics/{topicId}", "收藏指定论坛主题帖"),
            Map.entry("DELETE /api/v1/me/favorites/topics/{topicId}", "取消收藏指定论坛主题帖"),
            Map.entry("GET /api/v1/forum/moderation/scope", "查询当前用户的论坛版主管理权限范围"),
            Map.entry("GET /api/v1/forum/moderation/boards/{slug}/moderators", "查询指定版块的现任版主名单"),
            Map.entry("POST /api/v1/forum/moderation/boards/{slug}/apply", "提交论坛版块版主竞聘申请"),
            Map.entry("GET /api/v1/forum/moderation/queue", "分页查询版主辖区内待审主题帖队列"),
            Map.entry("POST /api/v1/forum/moderation/topics/{topicId}/review", "版主审核辖区待审主题帖"),
            Map.entry("POST /api/v1/forum/moderation/topics/{topicId}/pin", "版主设置或取消主题帖置顶"),
            Map.entry("POST /api/v1/forum/moderation/topics/{topicId}/feature", "版主设置或取消主题帖加精"),
            Map.entry("POST /api/v1/forum/moderation/topics/{topicId}/lock", "版主锁定或解锁主题帖回帖功能"),
            Map.entry("POST /api/v1/forum/moderation/topics/{topicId}/move", "版主将主题帖移动至其他版块"),
            Map.entry("POST /api/v1/forum/moderation/topics/{topicId}/withdraw", "版主下架退回违规主题帖并通知作者修改"),
            Map.entry("POST /api/v1/forum/moderation/topics/{topicId}/restore", "版主恢复已下架或回收站中的主题帖"),
            Map.entry("POST /api/v1/forum/moderation/topics/{topicId}/delete", "版主删除辖区内违规主题帖"),
            Map.entry("POST /api/v1/forum/moderation/topics/{topicId}/accept/{replyId}", "版主代为采纳提问帖最佳回答"),
            Map.entry("POST /api/v1/forum/moderation/replies/{replyId}/highlight", "版主标记或取消精彩回帖"),
            Map.entry("POST /api/v1/forum/moderation/replies/{replyId}/delete", "版主删除辖区内违规回帖"),

            // 6. 媒体资源与分片上传
            Map.entry("GET /api/v1/media", "分页查询个人媒体素材库列表"),
            Map.entry("GET /api/v1/media/lookup", "按资源标识批量查询媒体素材摘要"),
            Map.entry("GET /api/v1/media/session", "刷新浏览器媒体边缘网关访问会话"),
            Map.entry("POST /api/v1/media/{assetId}/grants", "签发媒体文件预览或附件下载直连许可"),
            Map.entry("GET /api/v1/media/{assetId}/content", "读取或重定向访问媒体资源二进制流（支持 Range）"),
            Map.entry("PATCH /api/v1/media/{assetId}", "重命名个人媒体库中的素材文件"),
            Map.entry("DELETE /api/v1/media/{assetId}", "删除个人媒体库中未被引用的素材"),
            Map.entry("POST /api/v1/media/batch/delete", "批量删除个人媒体库中未被引用的素材"),
            Map.entry("POST /api/v1/media/uploads", "创建媒体或大文件分片上传会话（支持幂等键）"),
            Map.entry("GET /api/v1/media/uploads/{sessionId}", "查询分片上传会话进度与状态"),
            Map.entry("DELETE /api/v1/media/uploads/{sessionId}", "中止并清理未完成的分片上传会话"),
            Map.entry("GET /api/v1/media/uploads/{sessionId}/parts", "列出上传会话已成功接收的分片"),
            Map.entry("POST /api/v1/media/uploads/{sessionId}/parts/{partNumber}/authorization", "签发单个文件分片的存储直传预签名凭证"),
            Map.entry("PUT /api/v1/media/uploads/{sessionId}/parts/{partNumber}", "通过服务端代理上传单个文件分片"),
            Map.entry("POST /api/v1/media/uploads/{sessionId}/complete", "完成全部分片校验合并并生成媒体资源"),

            // 7. 用户资料、钱包与装扮
            Map.entry("GET /api/v1/me/profile", "获取当前登录用户完整个人资料"),
            Map.entry("PATCH /api/v1/me/profile", "更新当前用户昵称、头像、简介等个人资料"),
            Map.entry("GET /api/v1/me/privacy", "获取个人主页与活动动态隐私设置"),
            Map.entry("PATCH /api/v1/me/privacy", "更新个人主页与活动动态隐私设置"),
            Map.entry("GET /api/v1/me/blocks", "获取个人已拉黑屏蔽的用户列表"),
            Map.entry("GET /api/v1/me/blocks/{targetUserId}", "查询指定用户是否已被当前用户拉黑"),
            Map.entry("PUT /api/v1/me/blocks/{targetUserId}", "将指定用户加入个人黑名单并阻断双向私信"),
            Map.entry("DELETE /api/v1/me/blocks/{targetUserId}", "将指定用户移出个人黑名单"),
            Map.entry("GET /api/v1/me/theme", "获取用户云端同步的界面主题配色配置"),
            Map.entry("PUT /api/v1/me/theme", "保存用户自定义界面主题配色配置"),
            Map.entry("DELETE /api/v1/me/theme", "重置用户主题配色为站点默认方案"),
            Map.entry("GET /api/v1/me/history", "分页查询个人作品浏览历史足迹"),
            Map.entry("PUT /api/v1/me/history/{articleId}", "记录或更新单篇作品的浏览历史"),
            Map.entry("DELETE /api/v1/me/history/{articleId}", "删除单条作品浏览历史记录"),
            Map.entry("DELETE /api/v1/me/history", "清空个人全部浏览历史记录"),
            Map.entry("GET /api/v1/me/wallet/history", "分页查询个人积分与钱包变动历史"),
            Map.entry("GET /api/v1/me/wallet/records", "分页查询个人账户资金与积分账单明细"),
            Map.entry("GET /api/v1/me/orders", "分页查询个人通行证与虚拟权益购买记录"),
            Map.entry("GET /api/v1/me/pass", "查询当前用户内容通行证权益与下载额度状态"),
            Map.entry("GET /api/v1/me/pass/purchases", "查询个人内容通行证历史开通订单"),
            Map.entry("POST /api/v1/me/pass/purchases", "购买或续费站点内容通行证方案"),
            Map.entry("GET /api/v1/me/decorations", "获取个人装扮衣橱与当前佩戴状态"),
            Map.entry("POST /api/v1/me/decorations/purchases", "在装扮商城兑换或购买个性装扮"),
            Map.entry("PUT /api/v1/me/decorations/equipped", "佩戴指定的头像框或头衔装扮"),
            Map.entry("DELETE /api/v1/me/decorations/equipped/{kind}", "卸下指定槽位的当前已佩戴装扮"),
            Map.entry("GET /api/v1/decorations/shop", "查询装扮商城在售头像框与头衔列表"),
            Map.entry("GET /api/v1/decorations/appearances", "批量查询多个用户当前佩戴的外观装扮"),
            Map.entry("GET /api/v1/growth/levels", "获取全站用户等级晋升经验规则表"),
            Map.entry("GET /api/v1/growth/stats", "查询当前用户等级、经验值与签到统计"),
            Map.entry("POST /api/v1/growth/signin", "执行每日签到并领取积分经验奖励"),
            Map.entry("GET /api/v1/growth/signin/calendar", "查询指定月份的个人签到日历记录"),
            Map.entry("GET /api/v1/growth/experience", "分页查询个人经验值获取明细记录"),
            Map.entry("GET /api/v1/users/{id}", "获取指定用户的公开个人主页资料"),
            Map.entry("PUT /api/v1/users/{id}/follow", "关注指定用户"),
            Map.entry("DELETE /api/v1/users/{id}/follow", "取消关注指定用户"),
            Map.entry("GET /api/v1/users/{id}/followers", "分页查询指定用户的粉丝列表"),
            Map.entry("GET /api/v1/users/{id}/following", "分页查询指定用户正在关注的用户列表"),

            // 8. 站内私信与系统通知
            Map.entry("GET /api/v1/messages/conversations", "获取个人私信最近联系人会话列表"),
            Map.entry("GET /api/v1/messages/history", "分页拉取与指定用户的私信聊天历史"),
            Map.entry("POST /api/v1/messages/conversations/{otherUserId}/read", "将与指定用户的私信会话标记为已读"),
            Map.entry("DELETE /api/v1/messages/conversations/{otherUserId}", "仅对当前用户隐藏与指定用户的私信会话"),
            Map.entry("POST /api/v1/messages/{messageId}/recall", "在两分钟内撤回自己发送的单条私信消息"),
            Map.entry("GET /api/v1/messages/unread", "查询当前用户未读私信总条数"),
            Map.entry("GET /api/v1/messages/notifications", "分页获取系统互动与审核通知列表"),
            Map.entry("GET /api/v1/messages/notifications/unread", "获取各分类未读系统通知计数"),
            Map.entry("POST /api/v1/messages/notifications/{id}/read", "将单条系统通知标记为已读"),
            Map.entry("POST /api/v1/messages/notifications/read", "一键将全部未读系统通知标记为已读"),
            Map.entry("GET /api/v1/messages/notifications/preferences", "获取当前用户的站内通知免打扰偏好配置"),
            Map.entry("PUT /api/v1/messages/notifications/preferences", "更新当前用户的站内通知免打扰偏好配置"),

            // 9. 周边商城与买家订单
            Map.entry("GET /api/v1/commerce/storefront/categories", "获取周边商城公开商品分类树"),
            Map.entry("GET /api/v1/commerce/storefront/discovery", "获取商城首页精选导购与专题橱窗"),
            Map.entry("GET /api/v1/commerce/storefront/products", "分页检索商城在售周边商品目录"),
            Map.entry("GET /api/v1/commerce/storefront/suggest", "获取商城商品搜索关键词联想建议"),
            Map.entry("GET /api/v1/commerce/storefront/products/{productId}", "获取在售商品详情、规格库存与促销信息"),
            Map.entry("GET /api/v1/commerce/storefront/products/{productId}/evaluations", "分页查询商品买家真实评价列表"),
            Map.entry("GET /api/v1/commerce/storefront/products/{productId}/evaluations/summary", "获取商品评分分布与好评率摘要"),
            Map.entry("GET /api/v1/commerce/storefront/shops/{merchantId}", "获取店铺公开主页资料"),
            Map.entry("GET /api/v1/commerce/storefront/shops/{merchantId}/offers", "获取店铺当前生效的满减与优惠活动"),
            Map.entry("GET /api/v1/commerce/shops/{merchantId}/contact", "获取已认证店铺的客服联系方式"),
            Map.entry("GET /api/v1/commerce/favorites", "分页查询个人收藏的周边商品列表"),
            Map.entry("GET /api/v1/commerce/favorites/contains", "批量查询商品是否已被当前用户收藏"),
            Map.entry("PUT /api/v1/commerce/favorites/{productId}", "收藏指定周边商品"),
            Map.entry("DELETE /api/v1/commerce/favorites/{productId}", "取消收藏指定周边商品"),
            Map.entry("GET /api/v1/commerce/cart", "获取当前用户购物车商品清单与实时价格"),
            Map.entry("POST /api/v1/commerce/cart/items", "添加商品规格到购物车"),
            Map.entry("PUT /api/v1/commerce/cart/items/{itemId}", "修改购物车条目购买数量"),
            Map.entry("DELETE /api/v1/commerce/cart/items", "从购物车批量移除选定条目"),
            Map.entry("GET /api/v1/commerce/addresses", "获取个人收货地址簿列表"),
            Map.entry("POST /api/v1/commerce/addresses", "新增个人收货地址"),
            Map.entry("PUT /api/v1/commerce/addresses/{addressId}", "编辑指定收货地址信息"),
            Map.entry("DELETE /api/v1/commerce/addresses/{addressId}", "删除指定收货地址"),
            Map.entry("POST /api/v1/commerce/addresses/{addressId}/default", "将指定收货地址设为默认地址"),
            Map.entry("POST /api/v1/commerce/orders/quote", "结算前试算商品优惠、运费与应付明细"),
            Map.entry("POST /api/v1/checkouts", "幂等提交结算并拆单生成待支付订单"),
            Map.entry("GET /api/v1/commerce/orders", "分页查询买家实物商品订单列表"),
            Map.entry("GET /api/v1/commerce/orders/{orderId}", "获取买家订单完整详情与物流轨迹"),
            Map.entry("POST /api/v1/commerce/orders/{orderId}/pay", "发起订单在线支付请求"),
            Map.entry("POST /api/v1/commerce/orders/pay/batch", "为多笔待支付现金订单发起合并在线支付"),
            Map.entry("POST /api/v1/commerce/orders/{orderId}/payment/sync", "主动同步订单支付网关确认状态"),
            Map.entry("POST /api/v1/commerce/orders/{orderId}/cancel", "取消尚未支付或未发货的买家订单"),
            Map.entry("POST /api/v1/commerce/orders/{orderId}/receipt", "买家确认收货并触发结算周期"),
            Map.entry("GET /api/v1/commerce/orders/{orderId}/evaluations", "查看当前订单已提交的商品评价"),
            Map.entry("POST /api/v1/commerce/orders/{orderId}/lines/{lineId}/evaluation", "对已收货订单明细发表图文评价"),
            Map.entry("GET /api/v1/commerce/orders/{orderId}/claims", "查询指定订单关联的售后申请记录"),
            Map.entry("GET /api/v1/commerce/claims", "分页查询买家发起的售后退款/退货列表"),
            Map.entry("POST /api/v1/commerce/claims", "买家发起订单退款或退货退款申请"),
            Map.entry("GET /api/v1/commerce/claims/{afterSaleId}", "获取买家售后单处理进度与协商历史"),
            Map.entry("POST /api/v1/commerce/claims/{afterSaleId}/shipment", "买家填写退货寄回物流单号"),
            Map.entry("POST /api/v1/commerce/claims/{afterSaleId}/escalate", "买家申请平台客服介入裁决争议售后"),
            Map.entry("POST /api/v1/commerce/claims/{afterSaleId}/withdraw", "买家主动撤回售后维权申请"),
            Map.entry("GET /api/v1/commerce/payments/channels", "查询站点当前可用的在线支付渠道"),
            Map.entry("GET /api/v1/commerce/payments/launch/{ticket}", "通过一次性支付票据渲染并自动提交在线支付表单"),
            Map.entry("GET /api/v1/commerce/payments/recharges", "分页查询个人钱包在线充值订单记录"),
            Map.entry("POST /api/v1/commerce/payments/recharges", "发起个人钱包余额充值支付单"),
            Map.entry("POST /api/v1/commerce/payments/recharges/{payNo}/sync", "主动同步钱包充值单支付到账状态"),
            Map.entry("POST /api/v1/commerce/payments/groups/{groupId}/sync", "主动同步合并支付组网关确认状态并更新组内订单"),

            // 10. 商户入驻与店铺履约
            Map.entry("POST /api/v1/commerce/merchants/applications", "提交周边商城商户入驻开店申请"),
            Map.entry("GET /api/v1/commerce/merchants/applications/mine", "查询个人提交的商户入驻申请审核状态"),
            Map.entry("POST /api/v1/commerce/merchants/applications/{applicationId}/withdraw", "撤回待审核的商户入驻申请"),
            Map.entry("GET /api/v1/commerce/merchant/shop", "获取当前商户工作台与店铺基础资料"),
            Map.entry("PUT /api/v1/commerce/merchant/shop", "更新店铺名称、公告、头像与客服信息"),
            Map.entry("GET /api/v1/commerce/merchant/shipping", "获取店铺基础运费与包邮门槛配置"),
            Map.entry("PUT /api/v1/commerce/merchant/shipping", "保存店铺基础运费与包邮门槛配置"),
            Map.entry("GET /api/v1/commerce/merchant/returns/address", "获取店铺售后退货收件地址配置"),
            Map.entry("PUT /api/v1/commerce/merchant/returns/address", "保存店铺售后退货收件地址配置"),
            Map.entry("GET /api/v1/commerce/merchant/discount", "获取店铺级满减促销活动配置"),
            Map.entry("PUT /api/v1/commerce/merchant/discount", "创建或更新店铺级满减促销活动"),
            Map.entry("DELETE /api/v1/commerce/merchant/discount", "停用并取消店铺级满减促销活动"),
            Map.entry("GET /api/v1/commerce/merchant/products", "分页查询店铺旗下全部商品与库存状态"),
            Map.entry("POST /api/v1/commerce/merchant/products", "新建店铺商品基础草稿"),
            Map.entry("POST /api/v1/commerce/merchant/products/workspace", "通过一体化工作区创建商品及完整规格"),
            Map.entry("GET /api/v1/commerce/merchant/products/{productId}", "获取商户编辑态商品与全量 SKU 详情"),
            Map.entry("PUT /api/v1/commerce/merchant/products/{productId}", "更新店铺商品基础资料"),
            Map.entry("PUT /api/v1/commerce/merchant/products/{productId}/workspace", "一体化保存商品详情与多规格库存"),
            Map.entry("DELETE /api/v1/commerce/merchant/products/{productId}", "删除店铺未上架或已下架商品"),
            Map.entry("POST /api/v1/commerce/merchant/products/{productId}/submit", "提交店铺商品进入上架审核"),
            Map.entry("POST /api/v1/commerce/merchant/products/{productId}/delist", "主动下架店铺在售商品"),
            Map.entry("PUT /api/v1/commerce/merchant/products/{productId}/skus", "新增或保存商品单条规格（SKU）"),
            Map.entry("DELETE /api/v1/commerce/merchant/products/{productId}/skus/{skuId}", "移除商品指定规格（SKU）"),
            Map.entry("POST /api/v1/commerce/merchant/products/{productId}/skus/{skuId}/active", "启用或停用商品指定规格（SKU）"),
            Map.entry("GET /api/v1/commerce/merchant/products/{productId}/discount", "获取单品限时折扣配置"),
            Map.entry("PUT /api/v1/commerce/merchant/products/{productId}/discount", "设置或更新单品限时折扣"),
            Map.entry("DELETE /api/v1/commerce/merchant/products/{productId}/discount", "取消单品限时折扣"),
            Map.entry("GET /api/v1/commerce/merchant/orders", "分页查询店铺履约订单列表"),
            Map.entry("GET /api/v1/commerce/merchant/orders/summary", "获取店铺待发货、运输中与待处理订单统计"),
            Map.entry("GET /api/v1/commerce/merchant/orders/{orderId}", "获取店铺视角订单履约详情"),
            Map.entry("POST /api/v1/commerce/merchant/orders/{orderId}/ship", "登记订单物流单号并确认发货"),
            Map.entry("GET /api/v1/commerce/merchant/orders/{orderId}/claims", "查询店铺订单关联的售后单列表"),
            Map.entry("GET /api/v1/commerce/merchant/claims", "分页查询店铺待处理与历史售后单"),
            Map.entry("GET /api/v1/commerce/merchant/claims/{afterSaleId}", "获取店铺售后单详情"),
            Map.entry("POST /api/v1/commerce/merchant/claims/{afterSaleId}/approve", "商户同意售后退款或同意买家寄回退货"),
            Map.entry("POST /api/v1/commerce/merchant/claims/{afterSaleId}/receipt", "商户确认签收退货包裹并放行退款"),
            Map.entry("POST /api/v1/commerce/merchant/claims/{afterSaleId}/reject", "商户拒绝不合理的售后申请并说明理由"),
            Map.entry("GET /api/v1/commerce/merchant/evaluations", "分页查询店铺收到的商品评价列表"),
            Map.entry("POST /api/v1/commerce/merchant/evaluations/{evaluationId}/reply", "商户公开回复买家商品评价"),
            Map.entry("GET /api/v1/commerce/merchant/settlements/summary", "获取店铺待结算与可提现资金概览"),
            Map.entry("GET /api/v1/commerce/merchant/settlements", "分页查询店铺订单资金结算流水"),
            Map.entry("GET /api/v1/commerce/merchant/payout", "获取店铺已绑定的提现收款账户信息"),
            Map.entry("PUT /api/v1/commerce/merchant/payout", "绑定或更新店铺提现收款账户"),
            Map.entry("GET /api/v1/commerce/merchant/withdrawals/policy", "获取商户提现最低门槛与手续费策略"),
            Map.entry("GET /api/v1/commerce/merchant/withdrawals", "分页查询店铺历史提现申请记录"),
            Map.entry("POST /api/v1/commerce/merchant/withdrawals", "提交店铺可提现余额提现申请"),
            Map.entry("POST /api/v1/commerce/merchant/withdrawals/{withdrawalId}/cancel", "取消尚未进入打款流程的提现申请"),

            // 11. 站点配置、文档与治理
            Map.entry("GET /api/v1/system/settings", "获取站点公开基础信息、功能开关与底栏一言配置"),
            Map.entry("GET /api/v1/system/storage/origins", "获取站点受信任的外部对象存储跨域源清单"),
            Map.entry("GET /api/v1/content/documents/categories", "获取用户帮助文档全部分类目录"),
            Map.entry("GET /api/v1/content/documents", "分页检索或按分类列出已发布用户文档"),
            Map.entry("GET /api/v1/content/documents/resolve", "按旧版或关联路由解析对应的帮助文档标识"),
            Map.entry("GET /api/v1/content/documents/{slug}", "获取单篇已发布用户文档完整正文"),
            Map.entry("POST /api/v1/moderation/reports", "对违规作品、评论、帖子或回帖提交社区举报"),
            Map.entry("GET /api/v1/moderation/reports/mine", "分页查询当前用户提交的举报记录与处理进度"),
            Map.entry("GET /api/v1/moderation/sanctions/mine", "查询当前用户的处罚记录与申诉状态"),
            Map.entry("POST /api/v1/moderation/sanctions/{sanctionId}/appeal", "对本人受到的处罚提交申诉申请")
    );

    private OpenApiReferenceMetadata() {}

    static List<Tag> openApiTags() {
        return DOMAINS.stream().map(DomainGroup::toOpenApiTag).toList();
    }

    static DomainGroup resolveDomain(String path) {
        if (path.startsWith("/api/oauth/") || path.startsWith("/api/v1/auth/")) return DOMAIN_BY_KEY.get("oauth");
        if (path.startsWith("/api/v1/content/documents")) return DOMAIN_BY_KEY.get("system");
        if (path.startsWith("/api/v1/system/") || path.startsWith("/api/v1/moderation/")) return DOMAIN_BY_KEY.get("system");
        if (path.startsWith("/api/v1/content/")) return DOMAIN_BY_KEY.get("content");
        if (path.startsWith("/api/v1/interaction/") || path.equals("/api/v1/collections")
                || path.startsWith("/api/v1/collections/") || path.equals("/api/v1/users/{userId}/collections")) {
            return DOMAIN_BY_KEY.get("interaction");
        }
        if (path.startsWith("/api/v1/recommendations") || path.startsWith("/api/v1/feed/") || path.startsWith("/api/v1/search/")) {
            return DOMAIN_BY_KEY.get("discovery");
        }
        if (path.startsWith("/api/v1/forum/") || path.startsWith("/api/v1/me/favorites/topics")) return DOMAIN_BY_KEY.get("forum");
        if (path.startsWith("/api/v1/media")) return DOMAIN_BY_KEY.get("media");
        if (path.startsWith("/api/v1/messages/")) return DOMAIN_BY_KEY.get("messages");
        if (path.startsWith("/api/v1/commerce/merchant/") || path.startsWith("/api/v1/commerce/merchants/")) {
            return DOMAIN_BY_KEY.get("merchant");
        }
        if (path.equals("/api/v1/checkouts") || path.startsWith("/api/v1/commerce/")) return DOMAIN_BY_KEY.get("commerce");
        return DOMAIN_BY_KEY.get("account");
    }

    static void enrichPublicOperation(String path, HttpMethod method, Operation operation) {
        if (!ApiDocumentationGroups.isDocumentedInPublicSpec(path)) return;
        DomainGroup domain = resolveDomain(path);
        operation.setTags(List.of(domain.title()));
        operation.addExtension("x-domain", domain.key());
        if (operation.getSummary() == null || operation.getSummary().isBlank()) {
            String key = method.name().toUpperCase(Locale.ROOT) + " " + path;
            operation.setSummary(SUMMARIES.getOrDefault(key, fallbackSummary(method, path, operation.getOperationId())));
        }
        if (method == HttpMethod.GET && "/api/v1/commerce/storefront/products".equals(path)
                && operation.getParameters() != null) {
            for (var parameter : operation.getParameters()) {
                if ("sort".equals(parameter.getName())) {
                    StringSchema schema = new StringSchema();
                    schema.setDefault("latest");
                    schema.setEnum(List.of("latest", "price_asc", "price_desc", "sales_desc", "rating_desc"));
                    parameter.setSchema(schema);
                }
            }
        }
    }

    private static String fallbackSummary(HttpMethod method, String path, String operationId) {
        String action = switch (method.name()) {
            case "GET" -> path.endsWith("}") ? "获取资源详情" : "查询资源列表";
            case "POST" -> "提交或创建资源操作";
            case "PUT" -> "保存或更新资源状态";
            case "PATCH" -> "局部更新资源字段";
            case "DELETE" -> "删除或撤销指定资源";
            default -> "调用接口操作";
        };
        if (operationId != null && !operationId.isBlank()) {
            return action + " [" + operationId + "]";
        }
        return action + " " + path;
    }
}
