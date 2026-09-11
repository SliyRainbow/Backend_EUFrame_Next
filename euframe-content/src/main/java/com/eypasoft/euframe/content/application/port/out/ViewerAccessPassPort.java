package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.domain.model.ContentRating;

import java.util.Optional;

/**
 * 查看者内容通行证的出站端口。实现位于装配根（euframe-server），
 * 桥接到 user-contract 的 ContentAccessPassQuery——内容模块不认识身份域的存储。
 */
public interface ViewerAccessPassPort {

    /** 用户当前有效通行证的分级上限；无有效通行证（或值无法解析）时为空。 */
    Optional<ContentRating> activePassRating(long userId);
}
