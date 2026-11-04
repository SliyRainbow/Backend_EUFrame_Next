-- 标签同义词（别名）：把「紫悦」「TS」「暮光」这类写法并到一个规范标签「暮光闪闪」上。
--
-- 开发库上主角标签普遍一个角色五到九种写法（暮光闪闪 288 部、紫悦 178、TS 112、暮光 98、TwilightSparkle 81……），
-- 同一个兴趣被拆成一串互不相认的标签：画像碎、兴趣标签管理里一删一长串、按标签找作品也漏。
--
-- 做法同 Stack Overflow 的 tag synonyms、Danbooru 的 tag aliases：
--   * 合并时把挂着别名的作品一次性改挂规范标签（改写 content.article_tag），此后没有作品再挂别名；
--   * 别名行本身留在 content.tag，这张表记下它指向谁：以后谁再填「紫悦」，写入时自动换成「暮光闪闪」。
-- 读作品标签的地方（卡片、详情、推荐、搜索）因此都不用改，也不必在每条查询里解析别名。
--
-- 一个标签至多是一个规范标签的别名（主键 tag_id）。规范标签自己不能再是别名（不成链），
-- 由应用在同一事务里锁住相关行后校验——CHECK 约束看不到别的行。
-- 撤销别名只删这一行：已经改挂的作品不会改回去（原来挂的是哪个没有留存），只是之后新填写的不再被替换。
--
-- 锁与耗时：新建空表，不触碰已有数据。
CREATE TABLE content.tag_alias (
    tag_id           bigint                   NOT NULL,
    canonical_tag_id bigint                   NOT NULL,
    created_by       bigint,
    created_at       timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_tag_alias PRIMARY KEY (tag_id),
    CONSTRAINT ck_tag_alias_not_self CHECK (tag_id <> canonical_tag_id),
    CONSTRAINT fk_tag_alias_tag FOREIGN KEY (tag_id)
        REFERENCES content.tag (id) ON DELETE CASCADE,
    CONSTRAINT fk_tag_alias_canonical FOREIGN KEY (canonical_tag_id)
        REFERENCES content.tag (id) ON DELETE RESTRICT,
    CONSTRAINT fk_tag_alias_created_by FOREIGN KEY (created_by)
        REFERENCES identity.user_account (id) ON DELETE SET NULL
);

COMMENT ON TABLE content.tag_alias IS '标签别名：tag_id 是别名，写入作品标签时换成 canonical_tag_id；合并时已把挂别名的作品改挂规范标签';
COMMENT ON COLUMN content.tag_alias.created_by IS '做合并的管理员；账号删除后置空，别名照常生效';

-- 「这个规范标签有哪些别名」与外键 fk_tag_alias_canonical 的检查都走它。
CREATE INDEX idx_tag_alias_canonical ON content.tag_alias (canonical_tag_id);

-- 外键 fk_tag_alias_created_by 的索引：账号删除时置空要按它找行（每个外键都要有以它开头的索引）。
CREATE INDEX idx_tag_alias_created_by ON content.tag_alias (created_by);
