package com.eypasoft.euframe.engagement.interaction.application.port.out;

/** 评论正文入库前的白名单净化，以及给通知/列表用的纯文本投影。 */
public interface CommentContentSanitizerPort {
    /** 按评论白名单净化；净化后为空说明这条评论没有可见内容。 */
    String sanitize(String html);

    /** 纯文本投影：通知摘要、个人主页评论列表、后台审核都读这一份。 */
    String toText(String html);
}
