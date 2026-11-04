package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.application.query.ContentCreatorView;
import com.eypasoft.euframe.content.domain.model.ContentRating;

import java.util.List;

/** 创作者热度排名的读取端口：统计口径与公开 feed 一致（已发布、公开、未删除、分级不超过上限）。 */
public interface CreatorRankingReader {

    List<ContentCreatorView> topCreators(int limit, ContentRating viewerRating);
}
