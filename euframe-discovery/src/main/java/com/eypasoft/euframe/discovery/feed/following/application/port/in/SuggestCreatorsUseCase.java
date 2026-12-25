package com.eypasoft.euframe.discovery.feed.following.application.port.in;

import com.eypasoft.euframe.discovery.feed.following.application.query.SuggestedCreatorView;

import java.util.List;

/** 推荐关注：关注动态还空着时，给出值得关注的创作者（排除自己和已经关注的人）。 */
public interface SuggestCreatorsUseCase {

    List<SuggestedCreatorView> suggest(FollowingViewer viewer, int size);
}
