-- =====================================================================
-- v2_exam 库表初始化（04-数据模型与迁移设计.md §3.4 DDL 逐字落地，v2.0.0-frozen）
-- 幂等：全部 IF NOT EXISTS，可重复执行。4 表：
--   exam_paper / paper_question / exam_attempt / attempt_answer
-- 用途：
--   1) svc-exam L2 集成测试 @Sql 建表单源（测试资源 db/ 持有逐字同源副本，
--      DdlSyncTest 防漂移；deploy/v2/scripts 副本自发布工序补齐）；
--   2) svc-exam 主资源 spring.sql.init 自愈建表（arch R1 F-ARCH-01：compose 首拉
--      空库时服务启动即幂等建表，表已存在时为 no-op）。
-- 前置：v2_exam 库已存在（deploy/v2/init-db.sql 幂等建库；测试库 v2t_exam 由
--   JDBC createDatabaseIfNotExist 自动建）。
--
-- 【指定库用法·必读】本脚本刻意【不含 USE 语句】：服务内嵌执行（spring.sql.init/@Sql）
-- 的目标库由 JDBC URL 选定，脚本内 USE 会把测试库（v2t_exam）误写回 v2_exam。
-- 直挂 mysql 客户端时必须以库参数指定目标库，二选一：
--     docker exec -i v2-mysql mysql -uroot -p*** v2_exam < 本文件
--     docker exec v2-mysql mysql -uroot -p*** -e "source /tmp/v2-exam-schema.sql" v2_exam
-- =====================================================================

CREATE TABLE IF NOT EXISTS exam_paper (
  id          BIGINT       NOT NULL AUTO_INCREMENT,
  position_id   BIGINT       NOT NULL COMMENT '逻辑引用 v2_bank.position.id',
  position_code VARCHAR(20)  NOT NULL COMMENT '冗余岗位 code（05 E1 直接返回，免 Feign 反查）',
  name          VARCHAR(100) NOT NULL,
  mode        VARCHAR(20)  NOT NULL DEFAULT 'CUSTOM' COMMENT 'RANDOM 随机 / CUSTOM 按配置',
  config      JSON         NOT NULL COMMENT '{"durationMin":60,"items":[{"categoryId":3,"difficulty":2,"count":10},...]}',
  total_count INT          NOT NULL DEFAULT 0,
  duration_min INT         NOT NULL DEFAULT 60,
  status      TINYINT      NOT NULL DEFAULT 1,
  created_by  BIGINT       NULL,
  created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_position_status (position_id, status)
) COMMENT='试卷（组卷配置）';

CREATE TABLE IF NOT EXISTS paper_question (
  id            BIGINT NOT NULL AUTO_INCREMENT,
  paper_id      BIGINT NOT NULL COMMENT '逻辑引用 exam_paper.id',
  question_id   BIGINT NOT NULL COMMENT '逻辑引用 v2_bank.question.id',
  sort_order    INT    NOT NULL DEFAULT 0,
  q_title       VARCHAR(200) NOT NULL,
  q_difficulty  TINYINT NOT NULL,
  category_id   BIGINT NOT NULL COMMENT '分类快照（供 05 E8 byCategory 统计）',
  category_name VARCHAR(50) NOT NULL COMMENT '分类名快照',
  PRIMARY KEY (id),
  UNIQUE KEY uk_paper_question (paper_id, question_id)
) COMMENT='试卷题目（组卷时经 Feign 校验并落快照）';

CREATE TABLE IF NOT EXISTS exam_attempt (
  id           BIGINT      NOT NULL AUTO_INCREMENT,
  paper_id     BIGINT      NOT NULL,
  paper_name   VARCHAR(100) NOT NULL COMMENT '快照',
  user_id      BIGINT      NOT NULL,
  status       VARCHAR(20) NOT NULL DEFAULT 'ONGOING' COMMENT 'ONGOING/SUBMITTED/ABANDONED',
  score        DECIMAL(5,1) NULL COMMENT '自评加权百分制：score=Σ(10×{0:0,1:0.6,2:1})/题数×10，保留 1 位',
  duration_sec INT         NULL,
  question_count INT       NOT NULL DEFAULT 0,
  start_at     DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  submit_at    DATETIME    NULL,
  created_at   DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_user_status (user_id, status),      -- 我的考试/历史
  KEY idx_paper (paper_id)
) COMMENT='考试记录（E4101/E4102 冲突控制见 05 §5.4.5）';

CREATE TABLE IF NOT EXISTS attempt_answer (
  id            BIGINT NOT NULL AUTO_INCREMENT,
  attempt_id    BIGINT NOT NULL COMMENT '逻辑引用 exam_attempt.id',
  question_id   BIGINT NOT NULL,
  sort_order    INT    NOT NULL DEFAULT 0,
  q_title       VARCHAR(200) NOT NULL,
  q_difficulty  TINYINT NOT NULL,
  category_id   BIGINT NOT NULL COMMENT '分类快照（继承自 paper_question，供 E8 byCategory 统计）',
  category_name VARCHAR(50) NOT NULL COMMENT '分类名快照',
  content       MEDIUMTEXT NULL COMMENT '作答内容（暂存/提交同字段）',
  self_rating  TINYINT    NOT NULL DEFAULT -1 COMMENT '-1 未评 0 不会 1 模糊 2 掌握',
  updated_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_attempt_question (attempt_id, question_id)
) COMMENT='答题与自评（首版问答题自评制，AI 辅助评分归 2.1+）';
