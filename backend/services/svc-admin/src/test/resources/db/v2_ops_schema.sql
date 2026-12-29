-- =====================================================================
-- v2_ops 库表初始化（04-数据模型与迁移设计.md §3.6 DDL 逐字落地，v2.0.0-frozen）
-- 幂等：全部 IF NOT EXISTS，可重复执行。2 表：audit_log / sys_config
-- 用途：
--   1) svc-admin L2 集成测试 @Sql 建表单源（测试资源 db/ 持有逐字同源副本，
--      DdlSyncTest 防漂移；deploy/v2/scripts 副本自 M3 发布工序补齐）；
--   2) svc-admin 主资源 spring.sql.init 自愈建表（arch R1 F-ARCH-01：compose 首拉
--      空库时服务启动即幂等建表，表已存在时为 no-op）。
-- 前置：v2_ops 库已存在（deploy/v2/init-db.sql 幂等建库；测试库 v2t_ops 由
--   JDBC createDatabaseIfNotExist 自动建）。
--
-- 【指定库用法·必读】本脚本刻意【不含 USE 语句】：服务内嵌执行（spring.sql.init/@Sql）
-- 的目标库由 JDBC URL 选定，脚本内 USE 会把测试库（v2t_ops）误写回 v2_ops。
-- 直挂 mysql 客户端时必须以库参数指定目标库，二选一：
--     docker exec -i v2-mysql mysql -uroot -p*** v2_ops < 本文件
--     docker exec v2-mysql mysql -uroot -p*** -e "source /tmp/v2-ops-schema.sql" v2_ops
-- =====================================================================

CREATE TABLE IF NOT EXISTS audit_log (
  id          BIGINT      NOT NULL AUTO_INCREMENT,
  actor_id    BIGINT      NULL,
  actor_name  VARCHAR(50) NULL,
  service     VARCHAR(20) NOT NULL COMMENT '来源服务 svc-user/svc-bank/...',
  action      VARCHAR(50) NOT NULL COMMENT 'QUESTION_CREATE/IMPORT/QC_HANDLE/USER_DISABLE/CONFIG_UPDATE/...',
  target_type VARCHAR(30) NULL,
  target_id   VARCHAR(50) NULL,
  detail      JSON        NULL,
  ip          VARCHAR(45) NULL,
  created_at  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_actor (actor_id, created_at),
  KEY idx_action (action, created_at)
) COMMENT='管理操作审计（Feign 异步归口，02 §6）';

CREATE TABLE IF NOT EXISTS sys_config (
  id           BIGINT       NOT NULL AUTO_INCREMENT,
  config_key   VARCHAR(100) NOT NULL COMMENT '配置键（留足长度容纳 qc.highfreq.whitelist.<pos>.<cat>）',
  config_value VARCHAR(500) NOT NULL,
  description  VARCHAR(200) NULL,
  updated_by   BIGINT       NULL,
  updated_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_config_key (config_key)
) COMMENT='系统配置（键：ai.chat.daily-limit / ai.interview.daily-limit / register.enabled / import.max-questions-per-file / qc.highfreq.whitelist.*）';
