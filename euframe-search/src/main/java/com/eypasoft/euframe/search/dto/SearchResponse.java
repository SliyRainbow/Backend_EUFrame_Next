package com.eypasoft.euframe.search.dto;

import com.eypasoft.euframe.content.entity.Resource;
import com.eypasoft.euframe.user.entity.User;
import lombok.Data;
import java.util.List;

@Data
public class SearchResponse {
    // 联想词/综合建议
    private List<String> suggestions;

    // 分类结果
    private List<Resource> musics;
    private List<Resource> videos;
    private List<Resource> galleries;
    private List<User> users;

    // 统计数量 (用于前端显示 "查看全部 50+ 条视频")
    private long musicCount;
    private long videoCount;
    private long galleryCount;
    private long userCount;
}