-- =====================================================================
-- v2_user 库表初始化（04-数据模型与迁移设计.md §3.1 DDL 逐字落地，v2.0.0-frozen）
-- 幂等：全部 IF NOT EXISTS，可重复执行。
-- 用途：
--   1) compose/本地栈的 v2_user 库建表（容器内 mysql 客户端直连 v2_user 库执行）；
--   2) svc-user L2 集成测试 @Sql 建表单源（tests 同步持有副本并有 DdlSyncTest 防漂移）；
--   3) svc-user 主资源 spring.sql.init 自愈建表（arch R1 F-ARCH-01：compose 首拉空库
--      时服务启动即幂等建表，main/resources/db/ 持有副本，三方逐字同源互证）。
-- 前置：v2_user 库已存在（deploy/v2/init-db.sql 幂等建库）。
--
-- 【指定库用法·必读】本脚本刻意【不含 USE 语句】：服务内嵌执行（spring.sql.init/@Sql）
-- 的目标库由 JDBC URL 选定，脚本内 USE 会把测试库（v2t_user）误写回 v2_user。
-- 直挂 mysql 客户端时必须以库参数指定目标库，二选一：
--     docker exec -i v2-mysql mysql -uroot -p*** v2_user < 本文件
--     docker exec v2-mysql mysql -uroot -p*** -e "source /tmp/v2-user-schema.sql" v2_user
-- =====================================================================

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
  UNIQUE KEY uk_username (username),      -- 登录唯一入口；1.0 同名迁移不冲突
  UNIQUE KEY uk_wx_openid (wx_openid)     -- 扫码登录按 openid 定位；1.0 同款索引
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
  KEY idx_user_created (user_id, created_at)  -- 用户安全页「最近登录」倒序取 5 条
) COMMENT='登录审计';

-- ===== v2 头像接口增量（docs/v2/头像接口增量.md）：user_avatar 独立表 =====
-- 每账号最多一张（user_id 主键）；IF NOT EXISTS 对冷启与存量库均幂等，
-- 与 sys_user.avatar 的「/api/user/me/avatar?v=版本」标记配套（事务内同步回写）。
CREATE TABLE IF NOT EXISTS user_avatar (
  user_id    BIGINT     NOT NULL COMMENT '主人（= sys_user.id；读写在服务端经 UserContext 锁定本人）',
  jpeg       MEDIUMBLOB NOT NULL COMMENT '最终 320×320 JPEG（服务端重编码去元数据，≤512KiB）',
  version    INT        NOT NULL DEFAULT 1 COMMENT '版本标记（每次覆盖 +1）',
  updated_at DATETIME   NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (user_id)
) COMMENT='用户头像（2.0 个人中心增量，每账号最多一张）';
