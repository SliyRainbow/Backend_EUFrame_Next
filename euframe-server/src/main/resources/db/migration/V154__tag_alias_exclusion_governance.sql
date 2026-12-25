-- 标签同义词人工排除表：记录管理员或编辑确认「并非同义词」的标签对，供算法挖掘候选时永久跳过。
--
-- 无向对统一按主键大小升序存放（tag_low_id < tag_high_id），在第三范式下从结构上杜绝 (A, B) 与 (B, A) 重复登记。
-- 任一标签删除时级联清理排除记录；操作人账号删除后置空保留治理决策。
CREATE TABLE content.tag_alias_exclusion (
    tag_low_id  bigint                   NOT NULL,
    tag_high_id bigint                   NOT NULL,
    created_by  bigint,
    created_at  timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_tag_alias_exclusion PRIMARY KEY (tag_low_id, tag_high_id),
    CONSTRAINT ck_tag_alias_exclusion_order CHECK (tag_low_id < tag_high_id),
    CONSTRAINT fk_tag_alias_exclusion_low FOREIGN KEY (tag_low_id)
        REFERENCES content.tag (id) ON DELETE CASCADE,
    CONSTRAINT fk_tag_alias_exclusion_high FOREIGN KEY (tag_high_id)
        REFERENCES content.tag (id) ON DELETE CASCADE,
    CONSTRAINT fk_tag_alias_exclusion_created_by FOREIGN KEY (created_by)
        REFERENCES identity.user_account (id) ON DELETE SET NULL
);

COMMENT ON TABLE content.tag_alias_exclusion IS '标签同义词候选排除表：人工标记非同义关系后，同义词推荐算法不再重复提示该标签对';
COMMENT ON COLUMN content.tag_alias_exclusion.created_by IS '标记排除的编辑或管理员；账号删除后置空，排除规则照常生效';

CREATE INDEX idx_tag_alias_exclusion_high ON content.tag_alias_exclusion (tag_high_id);
CREATE INDEX idx_tag_alias_exclusion_created_by ON content.tag_alias_exclusion (created_by)
    WHERE created_by IS NOT NULL;
