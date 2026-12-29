-- =====================================================================
-- v2_learn 库表初始化（04-数据模型与迁移设计.md §3.3 DDL 逐字落地，v2.0.0-frozen）
-- 幂等：全部 IF NOT EXISTS，可重复执行。6 表：
--   favorite / learn_record / wrong_book / note / review_plan / route_progress
-- 用途：
--   1) svc-learning L2 集成测试 @Sql 建表单源（测试资源 db/ 持有逐字同源副本，
--      DdlSyncTest 防漂移；deploy/v2/scripts 副本自发布工序补齐）；
--   2) svc-learning 主资源 spring.sql.init 自愈建表（arch R1 F-ARCH-01：compose 首拉
--      空库时服务启动即幂等建表，表已存在时为 no-op）。
-- 前置：v2_learn 库已存在（deploy/v2/init-db.sql 幂等建库；测试库 v2t_learn 由
--   JDBC createDatabaseIfNotExist 自动建）。
--
-- 【指定库用法·必读】本脚本刻意【不含 USE 语句】：服务内嵌执行（spring.sql.init/@Sql）
-- 的目标库由 JDBC URL 选定，脚本内 USE 会把测试库（v2t_learn）误写回 v2_learn。
-- 直挂 mysql 客户端时必须以库参数指定目标库，二选一：
--     docker exec -i v2-mysql mysql -uroot -p*** v2_learn < 本文件
--     docker exec v2-mysql mysql -uroot -p*** -e "source /tmp/v2-learn-schema.sql" v2_learn
-- =====================================================================

CREATE TABLE IF NOT EXISTS favorite (
  id          BIGINT NOT NULL AUTO_INCREMENT,
  user_id     BIGINT NOT NULL,
  question_id BIGINT NOT NULL COMMENT '逻辑引用 v2_bank.question.id',
  q_title     VARCHAR(200) NOT NULL COMMENT '快照',
  q_difficulty TINYINT NOT NULL COMMENT '快照',
  position_code VARCHAR(20) NOT NULL COMMENT '快照',
  created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_user_question (user_id, question_id),  -- 收藏幂等（重复收藏 → L4101）
  KEY idx_user_created (user_id, created_at)           -- 收藏页按时间倒序分页（修复 1.0 D2 的数据面）
) COMMENT='收藏';

CREATE TABLE IF NOT EXISTS learn_record (
  id           BIGINT NOT NULL AUTO_INCREMENT,
  user_id      BIGINT NOT NULL,
  question_id  BIGINT NOT NULL,
  q_title      VARCHAR(200) NOT NULL,
  q_difficulty TINYINT NOT NULL,
  position_code VARCHAR(20) NOT NULL,
  status       TINYINT NOT NULL DEFAULT 0 COMMENT '0 未学 1 已掌握(已学) 2 待复习（D3 修复：错题移出=已掌握 同步本表）',
  read_count   INT    NOT NULL DEFAULT 0 COMMENT '仅由 POST /records/{id}/read 递增（D1 修复：改状态不再累加）',
  last_read_at DATETIME NULL,
  learned_at   DATETIME NULL COMMENT '标记已学时间',
  created_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_user_question (user_id, question_id),
  KEY idx_user_status (user_id, status)     -- 进度列表筛选 + 工作台掌握度统计
) COMMENT='学习进度';

CREATE TABLE IF NOT EXISTS wrong_book (
  id           BIGINT NOT NULL AUTO_INCREMENT,
  user_id      BIGINT NOT NULL,
  question_id  BIGINT NOT NULL,
  q_title      VARCHAR(200) NOT NULL,
  q_difficulty TINYINT NOT NULL,
  position_code VARCHAR(20) NOT NULL,
  wrong_count  INT    NOT NULL DEFAULT 1,
  resolved     TINYINT NOT NULL DEFAULT 0 COMMENT '0 未解决 1 已解决（移出错题本；D3：同步 learn_record.status=1）',
  wrong_at     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '最近一次加错时间',
  created_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_user_question (user_id, question_id),
  KEY idx_user_resolved (user_id, resolved)
) COMMENT='错题本';

CREATE TABLE IF NOT EXISTS note (
  id           BIGINT NOT NULL AUTO_INCREMENT,
  user_id      BIGINT NOT NULL,
  question_id  BIGINT NOT NULL,
  q_title      VARCHAR(200) NOT NULL,
  position_code VARCHAR(20) NOT NULL,
  content      MEDIUMTEXT NOT NULL,
  created_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_user_question (user_id, question_id),  -- 每题一篇，upsert
  KEY idx_user_updated (user_id, updated_at)
) COMMENT='题目笔记';

CREATE TABLE IF NOT EXISTS review_plan (
  id              BIGINT NOT NULL AUTO_INCREMENT,
  user_id         BIGINT NOT NULL,
  question_id     BIGINT NOT NULL,
  q_title         VARCHAR(200) NOT NULL COMMENT '写入时点标题快照（保障 L14 降级渲染）',
  q_difficulty    TINYINT NOT NULL COMMENT '写入时点难度快照',
  position_code   VARCHAR(20) NOT NULL COMMENT '写入时点岗位快照',
  stage           TINYINT NOT NULL DEFAULT 1 COMMENT 'SRS 阶段 1..7（间隔 1/2/4/7/15/30/60 天）',
  next_review_at  DATETIME NOT NULL COMMENT '下次复习时间（今日队列 = <= 今夜 24:00）',
  last_reviewed_at DATETIME NULL,
  status          TINYINT NOT NULL DEFAULT 0 COMMENT '0 进行中 1 毕业（7 阶段完成）2 暂停',
  created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_user_question (user_id, question_id),
  KEY idx_queue (user_id, status, next_review_at)   -- 今日复习队列主查询
) COMMENT='SRS 间隔复习计划（间隔算法见 05 §5.4.4，单测覆盖 06 §2）';

CREATE TABLE IF NOT EXISTS route_progress (
  id          BIGINT NOT NULL AUTO_INCREMENT,
  user_id     BIGINT NOT NULL,
  route_id    BIGINT NOT NULL COMMENT '逻辑引用 v2_bank.route.id',
  stage_id    BIGINT NOT NULL COMMENT '逻辑引用 v2_bank.route_stage.id',
  question_id BIGINT NOT NULL,
  done        TINYINT NOT NULL DEFAULT 0,
  done_at     DATETIME NULL,
  created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_user_question (user_id, question_id),  -- 题目在任意路线只记一次进度
  KEY idx_user_route (user_id, route_id)
) COMMENT='学习路线进度';
