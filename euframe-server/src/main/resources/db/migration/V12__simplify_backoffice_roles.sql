UPDATE identity.user_account SET role = 'ADMIN' WHERE role = 'SUPER_ADMIN';

ALTER TABLE identity.user_account DROP CONSTRAINT IF EXISTS ck_tb_user_role;
ALTER TABLE identity.user_account ADD CONSTRAINT ck_tb_user_role
    CHECK (role IS NULL OR role IN ('USER', 'EDITOR', 'MERCHANT', 'ADMIN', 'VIP'));
