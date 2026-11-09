package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.domain.model.DownloadPolicy;
import com.eypasoft.euframe.content.domain.model.ContentRating;

import java.util.Optional;

/** 读取游戏网盘链接的完整地址与提取码（受控信息，公开详情里没有）。 */
public interface GameDownloadLinkReader {

    /**
     * 链接所属作品对查看者可读（已发布、未删除、作者正常、分级不超上限），或查看者就是作者时才返回。
     *
     * @param viewerRating 查看者的分级上限，缺失按最严处理
     */
    Optional<LinkSecret> findRevealable(long linkId, long viewerId, ContentRating viewerRating);

    record LinkSecret(long linkId, long articleId, long authorId, String url, String extractionCode,
                      DownloadPolicy downloadPolicy) { }
}
