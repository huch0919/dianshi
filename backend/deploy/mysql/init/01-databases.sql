-- 三库分离 + 账号按库授权（plan D2）
-- 开发环境固定口令，生产由密钥管理系统注入，不使用本文件。
CREATE DATABASE IF NOT EXISTS ds_domain
    CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS ds_settlement
    CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS ds_pii
    CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;

CREATE USER IF NOT EXISTS 'app_domain'@'%' IDENTIFIED BY 'app_domain_dev';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, DROP, REFERENCES, TRIGGER
    ON ds_domain.* TO 'app_domain'@'%';

CREATE USER IF NOT EXISTS 'app_settlement'@'%' IDENTIFIED BY 'app_settlement_dev';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, DROP, REFERENCES, TRIGGER
    ON ds_settlement.* TO 'app_settlement'@'%';

CREATE USER IF NOT EXISTS 'app_pii'@'%' IDENTIFIED BY 'app_pii_dev';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, DROP, REFERENCES, TRIGGER
    ON ds_pii.* TO 'app_pii'@'%';

-- 账号只持有本库权限：app_domain 查询 ds_settlement 表必须被拒绝
GRANT USAGE ON *.* TO 'app_domain'@'%';
GRANT USAGE ON *.* TO 'app_settlement'@'%';
GRANT USAGE ON *.* TO 'app_pii'@'%';

FLUSH PRIVILEGES;
