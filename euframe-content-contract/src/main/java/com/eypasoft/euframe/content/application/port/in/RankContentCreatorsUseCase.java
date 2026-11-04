package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.application.query.ContentCreatorView;
import com.eypasoft.euframe.content.domain.model.ContentRating;

import java.util.List;

/** 按近期作品热度给创作者排名，供「推荐关注」这类入口挑人。 */
public interface RankContentCreatorsUseCase {

    int MAX_LIMIT = 100;

    /** 热度从高到低；只统计 viewerRating 看得到的公开作品。账号状态由调用方按用户目录再筛。 */
    List<ContentCreatorView> topCreators(int limit, ContentRating viewerRating);
}
