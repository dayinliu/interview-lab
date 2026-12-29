-- =====================================================================
-- v2_ai 库表初始化（04-数据模型与迁移设计.md §3.5 DDL 逐字落地，v2.0.0-frozen）
-- 幂等：全部 IF NOT EXISTS，可重复执行。4 表：
--   chat_session / chat_message / interview_record / ai_quota_daily
-- 用途：
--   1) svc-ai L2 集成测试 @Sql 建表单源（测试资源 db/ 持有逐字同源副本，
--      DdlSyncTest 防漂移；deploy/v2/scripts 副本自 M3 发布工序补齐）；
--   2) svc-ai 主资源 spring.sql.init 自愈建表（arch R1 F-ARCH-01：compose 首拉
--      空库时服务启动即幂等建表，表已存在时为 no-op）。
-- 前置：v2_ai 库已存在（deploy/v2/init-db.sql 幂等建库；测试库 v2t_ai 由
--   JDBC createDatabaseIfNotExist 自动建）。
--
-- 【指定库用法·必读】本脚本刻意【不含 USE 语句】：服务内嵌执行（spring.sql.init/@Sql）
-- 的目标库由 JDBC URL 选定，脚本内 USE 会把测试库（v2t_ai）误写回 v2_ai。
-- 直挂 mysql 客户端时必须以库参数指定目标库，二选一：
--     docker exec -i v2-mysql mysql -uroot -p*** v2_ai < 本文件
--     docker exec v2-mysql mysql -uroot -p*** -e "source /tmp/v2-ai-schema.sql" v2_ai
-- =====================================================================

CREATE TABLE IF NOT EXISTS chat_session (
  id          BIGINT       NOT NULL AUTO_INCREMENT,
  user_id     BIGINT       NOT NULL,
  type        VARCHAR(20)  NOT NULL DEFAULT 'CHAT' COMMENT 'CHAT 助教问答 / INTERVIEW 模拟面试',
  title       VARCHAR(100) NOT NULL DEFAULT '新会话',
  question_id BIGINT       NULL COMMENT '从题目页发起时的溯源（逻辑引用 v2_bank.question.id）',
  position_code VARCHAR(20) NULL COMMENT 'INTERVIEW 场次的岗位',
  status      TINYINT      NOT NULL DEFAULT 1 COMMENT '1 进行中 2 已结束 0 已删除',
  created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_user_type (user_id, type, status)
) COMMENT='AI 会话（问答与模拟面试共管道）';

CREATE TABLE IF NOT EXISTS chat_message (
  id                BIGINT      NOT NULL AUTO_INCREMENT,
  session_id        BIGINT      NOT NULL COMMENT '逻辑引用 chat_session.id',
  role              VARCHAR(10) NOT NULL COMMENT 'user/assistant/system',
  content           MEDIUMTEXT  NOT NULL,
  prompt_tokens     INT         NULL,
  completion_tokens INT         NULL,
  created_at        DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_session (session_id, created_at)
) COMMENT='AI 消息';

CREATE TABLE IF NOT EXISTS interview_record (
  id           BIGINT      NOT NULL AUTO_INCREMENT,
  session_id   BIGINT      NOT NULL COMMENT '逻辑引用 chat_session.id（type=INTERVIEW）',
  user_id      BIGINT      NOT NULL,
  position_code VARCHAR(20) NOT NULL,
  difficulty   TINYINT     NOT NULL DEFAULT 2,
  rounds       INT         NOT NULL DEFAULT 5 COMMENT '计划轮数',
  plan         JSON        NULL COMMENT '出题大纲 [{"round":1,"topic":"线程池","angle":"参数与执行流程"}]',
  scores       JSON        NULL COMMENT '{"dimensions":[{"name":"知识深度","score":82,"comment":"..."},...],"overall":78}',
  summary      TEXT        NULL COMMENT '综合评语与改进建议',
  finished_at  DATETIME    NULL,
  created_at   DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_session (session_id),
  KEY idx_user_created (user_id, created_at)
) COMMENT='模拟面试报告';

CREATE TABLE IF NOT EXISTS ai_quota_daily (
  id              BIGINT NOT NULL AUTO_INCREMENT,
  user_id         BIGINT NOT NULL,
  quota_date      DATE   NOT NULL,
  chat_used       INT    NOT NULL DEFAULT 0,
  chat_limit      INT    NOT NULL DEFAULT 20 COMMENT '写入当日生效值（快照，管理端改配置不影响已发额度）',
  interview_used  INT    NOT NULL DEFAULT 0,
  interview_limit INT    NOT NULL DEFAULT 3,
  created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_user_date (user_id, quota_date)
) COMMENT='AI 配额（Redis 计数为热路径，本表日切对账）';
