-- 文章评论区与论坛回复区的能力对齐：评论也要能贴图、贴代码块。
--
-- content_text 保留为纯文本投影（通知摘要、个人主页评论列表、后台审核都读它），
-- 新增 content_html 存净化后的富文本。存量评论 content_html 为空串，
-- 前端按空判断回落到纯文本渲染，行为与现在完全一致。
ALTER TABLE interaction.comment
    ADD COLUMN content_html varchar(8000) NOT NULL DEFAULT '';

COMMENT ON COLUMN interaction.comment.content_text IS
    '纯文本投影：通知摘要、列表回显与审核都读这一份，由 content_html 派生';
COMMENT ON COLUMN interaction.comment.content_html IS
    '净化后的富文本；空串表示这是一条纯文本老评论，按 content_text 渲染';
