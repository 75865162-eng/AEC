-- 2026-12-18 BCrypt 口令哈希（60 字符）需要比历史 MD5(32) 更宽的列
ALTER TABLE db_admin.t_user MODIFY COLUMN password VARCHAR(100) NULL, MODIFY COLUMN salt VARCHAR(100) NULL;
