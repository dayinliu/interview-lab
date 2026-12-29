-- =====================================================================
-- v2_bank 库表初始化（04-数据模型与迁移设计.md §3.2 DDL 逐字落地，v2.0.0-frozen）
-- 幂等：全部 IF NOT EXISTS，可重复执行。13 表：
--   position / category / knowledge_node / question / tag / question_tag /
--   import_batch / qc_issue / route / route_stage / route_stage_item /
--   collection / collection_item
-- 用途：
--   1) svc-bank L2 集成测试 @Sql 建表单源（测试资源 db/ 持有逐字同源副本，
--      DdlSyncTest 防漂移；deploy/v2/scripts 副本自 M3 发布工序补齐）；
--   2) svc-bank 主资源 spring.sql.init 自愈建表（arch R1 F-ARCH-01：compose 首拉
--      空库时服务启动即幂等建表，表已存在时为 no-op）。
-- 前置：v2_bank 库已存在（deploy/v2/init-db.sql 幂等建库；测试库 v2t_bank 由
--   JDBC createDatabaseIfNotExist 自动建）。
--
-- 【指定库用法·必读】本脚本刻意【不含 USE 语句】：服务内嵌执行（spring.sql.init/@Sql）
-- 的目标库由 JDBC URL 选定，脚本内 USE 会把测试库（v2t_bank）误写回 v2_bank。
-- 直挂 mysql 客户端时必须以库参数指定目标库，二选一：
--     docker exec -i v2-mysql mysql -uroot -p*** v2_bank < 本文件
--     docker exec v2-mysql mysql -uroot -p*** -e "source /tmp/v2-bank-schema.sql" v2_bank
-- =====================================================================

CREATE TABLE IF NOT EXISTS position (
  id              BIGINT      NOT NULL AUTO_INCREMENT,
  code            VARCHAR(20) NOT NULL COMMENT '岗位代码 java/frontend/test/ops',
  name            VARCHAR(50) NOT NULL COMMENT '岗位名',
  icon            VARCHAR(50) NULL,
  description     VARCHAR(200) NULL,
  question_target INT         NOT NULL DEFAULT 0 COMMENT '题量配额（07 §4 知识树配额的岗位汇总）',
  sort_order      INT         NOT NULL DEFAULT 0,
  status          TINYINT     NOT NULL DEFAULT 1 COMMENT '1 上架 0 隐藏（test/ops 预留=上架但灰态）',
  created_at      DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at      DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_code (code)                -- API 按岗位代码路由筛选（05 §5.4.2 position=）
) COMMENT='岗位';

CREATE TABLE IF NOT EXISTS category (
  id              BIGINT      NOT NULL AUTO_INCREMENT,
  position_id     BIGINT      NOT NULL COMMENT '逻辑引用 position.id',
  name            VARCHAR(50) NOT NULL,
  slug            VARCHAR(50) NOT NULL COMMENT 'URL 别名（07 导入 categorySlug）',
  icon            VARCHAR(50) NULL,
  description     VARCHAR(200) NULL,
  question_target INT         NOT NULL DEFAULT 0 COMMENT '分类配额（07 §4）',
  sort_order      INT         NOT NULL DEFAULT 0,
  status          TINYINT     NOT NULL DEFAULT 1 COMMENT '1 上架 0 下架',
  created_at      DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at      DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_position_slug (position_id, slug),   -- 同岗位内 slug 唯一；导入按「岗位+slug」定位分类
  UNIQUE KEY uk_position_name (position_id, name),   -- 同岗位内分类名唯一（1.0 uk_name 全局唯一，v2 收窄到岗位内）
  KEY idx_position_sort (position_id, sort_order)
) COMMENT='题目分类（岗位下平铺）';

CREATE TABLE IF NOT EXISTS knowledge_node (
  id           BIGINT      NOT NULL AUTO_INCREMENT,
  position_id  BIGINT      NOT NULL COMMENT '逻辑引用 position.id（冗余，树校验用）',
  category_id  BIGINT      NOT NULL COMMENT '逻辑引用 category.id（知识点树挂在分类下）',
  parent_id    BIGINT      NOT NULL DEFAULT 0 COMMENT '父节点 id，0=根（最多 2 级：level 1/2）',
  name         VARCHAR(50) NOT NULL,
  slug         VARCHAR(50) NOT NULL COMMENT '导入 knowledgeSlug / relatedKnowledge 引用键',
  target_count INT         NOT NULL DEFAULT 0 COMMENT '知识点配额（07 §4）',
  sort_order   INT         NOT NULL DEFAULT 0,
  status       TINYINT      NOT NULL DEFAULT 1,
  created_at   DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at   DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_position_slug (position_id, slug),  -- 同岗位内 slug 唯一，保证 relatedKnowledge / B4?knowledge= 无歧义定位
  KEY idx_category (category_id),                   -- 按分类拉知识点树
  KEY idx_parent (parent_id)                        -- 树展开
) COMMENT='知识点树（≤2 级）';

CREATE TABLE IF NOT EXISTS question (
  id             BIGINT      NOT NULL AUTO_INCREMENT,
  position_id    BIGINT      NOT NULL COMMENT '逻辑引用 position.id（冗余自 category，岗位级筛选免 JOIN）',
  category_id    BIGINT      NOT NULL COMMENT '逻辑引用 category.id',
  knowledge_id   BIGINT      NULL COMMENT '逻辑引用 knowledge_node.id',
  title          VARCHAR(200) NOT NULL COMMENT '标题（标准问法）',
  biz_key        CHAR(64)    NOT NULL COMMENT '唯一业务键=sha256(positionCode:categorySlug:normalizedTitle)，07 §3',
  -- ===== 9 维内容（07 §1 / 05 §5.4.2 同名字段）=====
  stem           MEDIUMTEXT  NULL COMMENT '① 面试题干 Markdown',
  quick_answer   TEXT        NULL COMMENT '② 面试速答（≤200 字）',
  deep_analysis  MEDIUMTEXT  NULL COMMENT '③ 深度解析',
  case_study     TEXT        NULL COMMENT '④ 实战案例',
  code_example   MEDIUMTEXT  NULL COMMENT '⑤ 代码示例 Markdown',
  pitfalls       TEXT        NULL COMMENT '⑥ 常见误区',
  follow_ups     JSON        NULL COMMENT '⑦ 面试官追问 [{"question","hint"}]',
  version_diff   TEXT        NULL COMMENT '⑧ 版本差异',
  related_ids    JSON        NULL COMMENT '⑨ 关联知识 knowledge_node.id 数组（展示时 bank 内解析为名称）',
  -- ===== 元数据 =====
  difficulty     TINYINT     NOT NULL DEFAULT 2 COMMENT '1 简单 2 中等 3 困难',
  frequency      TINYINT     NOT NULL DEFAULT 2 COMMENT '1 高频 2 常考 3 拓展（高频准入受 07 R05 白名单约束）',
  tags           VARCHAR(200) NULL COMMENT '自由标签逗号分隔（沿用 1.0 习惯；企业标签走 question_tag）',
  quality_score  TINYINT     NOT NULL DEFAULT 0 COMMENT '质检分 0~100（07 §5）',
  qc_status      TINYINT     NOT NULL DEFAULT 0 COMMENT '0 待检 1 通过 2 有问题',
  status         TINYINT     NOT NULL DEFAULT 0 COMMENT '2 草稿 1 上架 0 下架',
  view_count     INT         NOT NULL DEFAULT 0,
  sort_order     INT         NOT NULL DEFAULT 0,
  created_by     BIGINT      NULL COMMENT '逻辑引用 v2_user.sys_user.id',
  updated_by     BIGINT      NULL,
  created_at     DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at     DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_biz_key (biz_key),                       -- 增量导入 upsert 权威键（修复 1.0 D4）
  KEY idx_cat (category_id, status),                     -- 分类页列表（status 过滤上架）
  KEY idx_pos_freq (position_id, status, frequency),     -- 岗位级筛选 + 高频过滤
  KEY idx_knowledge (knowledge_id),                      -- 知识点筛选
  KEY idx_qc (qc_status, status),                        -- 质检工作台
  FULLTEXT KEY ft_search (title, stem, quick_answer) WITH PARSER ngram  -- 全文搜索（沿用 1.0 ngram 方案）
) COMMENT='题目（9 维）';

CREATE TABLE IF NOT EXISTS tag (
  id          BIGINT      NOT NULL AUTO_INCREMENT,
  position_id BIGINT      NOT NULL COMMENT '逻辑引用 position.id',
  name        VARCHAR(50) NOT NULL COMMENT '标签名（企业名或主题名）',
  type        VARCHAR(20) NOT NULL DEFAULT 'enterprise' COMMENT 'enterprise 企业高频 / topic 主题',
  hot_count   INT         NOT NULL DEFAULT 0 COMMENT '关联题数（冗余计数，导入/编辑时维护）',
  sort_order  INT         NOT NULL DEFAULT 0,
  status      TINYINT     NOT NULL DEFAULT 1,
  created_at  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_position_type_name (position_id, type, name)
) COMMENT='标签维度（企业高频标签功能 P1 的数据源）';

CREATE TABLE IF NOT EXISTS question_tag (
  id          BIGINT NOT NULL AUTO_INCREMENT,
  question_id BIGINT NOT NULL COMMENT '逻辑引用 question.id',
  tag_id      BIGINT NOT NULL COMMENT '逻辑引用 tag.id',
  PRIMARY KEY (id),
  UNIQUE KEY uk_question_tag (question_id, tag_id),   -- 防重复打标
  KEY idx_tag (tag_id)                                -- 按企业聚合题目列表
) COMMENT='题目-标签关联';

CREATE TABLE IF NOT EXISTS import_batch (
  id           BIGINT       NOT NULL AUTO_INCREMENT,
  file_name    VARCHAR(200) NOT NULL,
  file_md5     CHAR(32)     NOT NULL,
  position_code VARCHAR(20) NULL COMMENT '导入文件声明的岗位（与条目 position 校验一致）',
  total_count  INT NOT NULL DEFAULT 0,
  insert_count INT NOT NULL DEFAULT 0,
  update_count INT NOT NULL DEFAULT 0 COMMENT 'biz_key 命中的更新数（增量更新能力，修复 1.0 D4）',
  skip_count   INT NOT NULL DEFAULT 0,
  error_count  INT NOT NULL DEFAULT 0,
  dry_run      TINYINT NOT NULL DEFAULT 0 COMMENT '1=演练不入库',
  status       TINYINT NOT NULL DEFAULT 0 COMMENT '0 处理中 1 完成 2 失败',
  error_report MEDIUMTEXT NULL COMMENT '条目级错误 JSON [{line,code,message}]',
  operator_id  BIGINT NULL,
  created_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  finished_at  DATETIME NULL,
  PRIMARY KEY (id),
  KEY idx_created (created_at)                -- 批次列表倒序
) COMMENT='批量导入批次';

CREATE TABLE IF NOT EXISTS qc_issue (
  id         BIGINT      NOT NULL AUTO_INCREMENT,
  question_id BIGINT     NULL COMMENT '条目级问题为 NULL（导入时题目未建）',
  batch_id   BIGINT      NULL COMMENT '逻辑引用 import_batch.id',
  rule_code  VARCHAR(20) NOT NULL COMMENT '07 §5 规则号 R01..R14',
  severity   TINYINT     NOT NULL DEFAULT 1 COMMENT '1 提示 2 警告 3 阻断',
  detail     JSON        NULL COMMENT '问题上下文（命中片段/期望值）',
  status     TINYINT     NOT NULL DEFAULT 0 COMMENT '0 待处理 1 已修复 2 已忽略',
  handler_id BIGINT      NULL,
  handled_at DATETIME    NULL,
  created_at DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_status_sev (status, severity),      -- 质检工作台默认「待处理按严重度」
  KEY idx_question (question_id)
) COMMENT='质检问题';

CREATE TABLE IF NOT EXISTS route (
  id          BIGINT       NOT NULL AUTO_INCREMENT,
  position_id BIGINT       NOT NULL,
  name        VARCHAR(100) NOT NULL,
  slug        VARCHAR(100) NOT NULL,
  description VARCHAR(500) NULL,
  level       TINYINT      NOT NULL DEFAULT 2 COMMENT '1 入门 2 进阶 3 冲刺',
  est_days    INT          NOT NULL DEFAULT 30 COMMENT '预计天数',
  cover       VARCHAR(255) NULL,
  sort_order  INT          NOT NULL DEFAULT 0,
  status      TINYINT      NOT NULL DEFAULT 1,
  created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_position_slug (position_id, slug)
) COMMENT='学习路线（内容归 bank，进度归 v2_learn.route_progress）';

CREATE TABLE IF NOT EXISTS route_stage (
  id          BIGINT       NOT NULL AUTO_INCREMENT,
  route_id    BIGINT       NOT NULL COMMENT '逻辑引用 route.id',
  name        VARCHAR(100) NOT NULL,
  description VARCHAR(500) NULL,
  goal        VARCHAR(200) NULL COMMENT '阶段目标（完成标准描述）',
  sort_order  INT          NOT NULL DEFAULT 0,
  created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_route (route_id, sort_order)
) COMMENT='路线阶段';

CREATE TABLE IF NOT EXISTS route_stage_item (
  id          BIGINT NOT NULL AUTO_INCREMENT,
  stage_id    BIGINT NOT NULL COMMENT '逻辑引用 route_stage.id',
  question_id BIGINT NOT NULL COMMENT '逻辑引用 question.id',
  sort_order  INT    NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_stage_question (stage_id, question_id),
  KEY idx_question (question_id)
) COMMENT='阶段题目序列';

CREATE TABLE IF NOT EXISTS collection (
  id          BIGINT       NOT NULL AUTO_INCREMENT,
  position_id BIGINT       NOT NULL,
  name        VARCHAR(100) NOT NULL,
  slug        VARCHAR(100) NOT NULL,
  description VARCHAR(500) NULL,
  type        VARCHAR(20)  NOT NULL DEFAULT 'official' COMMENT '官方题单（首版唯一类型）',
  sort_order  INT          NOT NULL DEFAULT 0,
  status      TINYINT      NOT NULL DEFAULT 1,
  created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_position_slug (position_id, slug)
) COMMENT='专题题单（内容归 bank）';

CREATE TABLE IF NOT EXISTS collection_item (
  id           BIGINT NOT NULL AUTO_INCREMENT,
  collection_id BIGINT NOT NULL COMMENT '逻辑引用 collection.id',
  question_id  BIGINT NOT NULL,
  sort_order   INT    NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_collection_question (collection_id, question_id)
) COMMENT='题单条目';
