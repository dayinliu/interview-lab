-- =====================================================================
-- 1.0 → 2.0 用户迁移脚本（04-数据模型与迁移设计.md §6 幂等版，v2.0.0-frozen）
-- 仅迁移 sys_user（题库/学习记录走「重建通道」不迁移，04 §6.3）。
--
-- 【执行前提】
--   1. 在【v2 MySQL】上执行本脚本（docker exec -i v2-mysql mysql -uroot -p*** < 本文件）；
--   2. 脚本以只读方式引用源库 java_learn.sys_user——1.0 与 2.0 是两个 MySQL 实例
--      （02 §11 并存红线：宿主 3306 / v2 容器 3307），MySQL 不支持跨实例查询，
--      执行前需先把 1.0 的 sys_user 只读导出并导入到 v2 MySQL 的 java_learn 库（暂存）。
--      三步（arch R1 F-ARCH-04：原 mysqldump 单行命令缺暂存库创建/表结构说明/清理步骤）：
--        a) 先在 v2 MySQL 幂等创建暂存库（--no-create-info 只导数据行，
--           暂存库无需任何表结构，仅作数据行中转站）：
--          docker exec v2-mysql mysql -uroot -p*** \
--            -e "CREATE DATABASE IF NOT EXISTS java_learn DEFAULT CHARSET utf8mb4 COLLATE utf8mb4_general_ci;"
--        b) 1.0 侧只读导出数据行并灌入暂存库（--no-create-info：仅数据行不带 DDL；
--           --single-transaction：InnoDB 一致性快照，不锁 1.0 业务表）：
--          mysqldump -h 127.0.0.1 -P 3306 -uroot -p java_learn sys_user \
--            --no-create-info --single-transaction \
--            | docker exec -i v2-mysql mysql -uroot -p*** java_learn
--        c) 表结构来源说明：暂存 java_learn.sys_user 只有数据行（b 步不建表）——
--           本脚本 §3.1 DDL（与 v2-user-schema.sql 逐字同源）负责建 v2_user 目标表，
--           按 created_at 之后的列序逐列对位 INSERT（04 §6.1 BCrypt 原样兼容）。
--      （暂存库不含 1.0 凭据与业务数据，仅为跨实例搬运的中间站；1.0 库全程只读不动）
--   3. 用户数据卷已有 2.0 自注册账号时：本脚本幂等语义为「重跑前先清目标」（04 §6.2
--      TRUNCATE 后全量重导），重跑会覆盖 2.0 侧新增账号——迁移窗口应停写。
-- 【迁后清理】迁移与行数验证（脚本末节）通过后，删除 v2 MySQL 侧暂存库（中间站不再需要）：
--        docker exec v2-mysql mysql -uroot -p*** -e "DROP DATABASE IF EXISTS java_learn;"
--      （1.0 宿主机 3306 上的原库不受任何影响）
-- 【回滚】复制不搬移（04 §6.4）：1.0 库无损；TRUNCATE v2_user.sys_user 即回滚迁移结果。
-- =====================================================================

-- 0. 前置检查：记录源行数（应与迁移后 v2_user.sys_user 行数一致）
SELECT COUNT(*) AS src_cnt FROM java_learn.sys_user;

-- 1. 建 2.0 账号库（deploy/v2/init-db.sql 幂等建 6 库，此处幂等兜底）
CREATE DATABASE IF NOT EXISTS v2_user DEFAULT CHARSET utf8mb4 COLLATE utf8mb4_general_ci;
-- 1.5 切换到目标库（脚本自包含：§3.1 DDL 为非限定表名，无默认库直跑）
USE v2_user;

-- 2. 建表：04 §3.1 DDL（幂等 IF NOT EXISTS，与 deploy/v2/scripts/v2-user-schema.sql 逐字一致）
CREATE TABLE IF NOT EXISTS sys_user (
  id            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键（1.0 迁入，值保持不变）',
  username      VARCHAR(50)  NOT NULL COMMENT '登录名',
  password      VARCHAR(100) NOT NULL COMMENT 'BCrypt 密文（1.0 原样迁移，登录算法兼容）',
  nickname      VARCHAR(50)  NULL COMMENT '昵称',
  role          VARCHAR(20)  NOT NULL DEFAULT 'USER' COMMENT 'USER/ADMIN',
  status        TINYINT      NOT NULL DEFAULT 1 COMMENT '1 正常 0 禁用',
  wx_openid     VARCHAR(64)  NULL COMMENT '微信openid（mock 扫码绑定）',
  avatar        VARCHAR(255) NULL COMMENT '头像 URL（2.0 新增，本地默认空）',
  created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  last_login_at DATETIME     NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_username (username),
  UNIQUE KEY uk_wx_openid (wx_openid)
) COMMENT='用户（1.0 sys_user 结构 + avatar 新增列）';

CREATE TABLE IF NOT EXISTS user_login_log (
  id         BIGINT      NOT NULL AUTO_INCREMENT,
  user_id    BIGINT      NOT NULL COMMENT '逻辑引用 v2_user.sys_user.id',
  login_type VARCHAR(20) NOT NULL COMMENT 'PASSWORD/WECHAT_MOCK',
  success    TINYINT     NOT NULL DEFAULT 1 COMMENT '1 成功 0 失败',
  ip         VARCHAR(45) NULL,
  user_agent VARCHAR(200) NULL,
  created_at DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_user_created (user_id, created_at)
) COMMENT='登录审计';

-- 3. 迁移（幂等：重跑前先清目标，04 §6.2）；avatar 为 2.0 新增列置 NULL
TRUNCATE TABLE v2_user.sys_user;
INSERT INTO v2_user.sys_user
  (id, username, password, nickname, role, status, wx_openid, created_at, updated_at, last_login_at)
SELECT id, username, password, nickname, role, status, wx_openid, created_at, updated_at, last_login_at
FROM java_learn.sys_user;

-- 4. 迁移后验证（04 §6.2）
SELECT COUNT(*) AS dst_cnt FROM v2_user.sys_user;                               -- 应 = src_cnt
SELECT COUNT(*) AS bad_cipher_cnt FROM v2_user.sys_user WHERE password NOT LIKE '$2%'; -- 应 = 0（BCrypt 校验）
SELECT COUNT(*) AS admin_cnt FROM v2_user.sys_user WHERE role='ADMIN';         -- 应与源一致（ADMIN 保留管理员）
