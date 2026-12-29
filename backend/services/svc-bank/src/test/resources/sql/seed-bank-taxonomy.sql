-- L2 种子：岗位/分类/知识点/企业标签/路线/题单（07 §4 词表子集，显式 id 便于断言）。
-- 知识点全部挂在分类下（≤2 级：根=分类内一级节点，本种子全部为根节点 level 1，
-- java-basics 另挂一个二级节点演示树形）。
-- whitelist 归属以 v2.bank.qc.highfreq-whitelist 配置为准（application.yml 冻结默认）。

-- 岗位：java(1, target 500) / frontend(2, target 300) / test(3)+ops(4) target 0 预留灰态（07 §4.3）
INSERT INTO position (id, code, name, icon, description, question_target, sort_order, status) VALUES
  (1, 'java', 'Java 后端', 'java', 'Java 后端面试题库', 500, 1, 1),
  (2, 'frontend', '前端', 'fe', '前端面试题库', 300, 2, 1),
  (3, 'test', '测试', 'test', '建设中（预留灰态）', 0, 3, 1),
  (4, 'ops', '运维', 'ops', '建设中（预留灰态）', 0, 4, 1);

-- 分类（java）
INSERT INTO category (id, position_id, name, slug, question_target, sort_order, status) VALUES
  (11, 1, '集合框架', 'collections', 45, 1, 1),
  (12, 1, '并发编程', 'concurrent', 75, 2, 1),
  (13, 1, 'JVM 与调优', 'jvm', 65, 3, 1),
  (14, 1, 'MySQL 与存储', 'mysql', 55, 4, 1),
  (15, 1, 'Redis 与缓存', 'redis', 45, 5, 1),
  (16, 1, 'Spring 生态', 'spring', 50, 6, 1),
  (17, 1, '分布式与微服务', 'distributed', 45, 7, 1),
  (18, 1, '消息队列', 'mq', 30, 8, 1),
  (19, 1, '系统设计与场景', 'design', 35, 9, 1),
  (10, 1, 'Java 基础与语法', 'java-basics', 55, 0, 1);
-- 分类（frontend）
INSERT INTO category (id, position_id, name, slug, question_target, sort_order, status) VALUES
  (21, 2, 'HTML/CSS 基础', 'html-css', 45, 1, 1),
  (22, 2, 'JavaScript 核心', 'js-core', 65, 2, 1),
  (23, 2, 'TypeScript', 'typescript', 25, 3, 1),
  (24, 2, 'Vue 3 生态', 'vue3', 55, 4, 1),
  (25, 2, '浏览器与网络', 'browser-network', 45, 5, 1),
  (26, 2, '工程化与性能', 'engineering', 35, 6, 1),
  (27, 2, '手写题与算法场景', 'coding', 30, 7, 1);

-- 知识点（collections 11）
INSERT INTO knowledge_node (id, position_id, category_id, parent_id, name, slug, target_count, sort_order, status) VALUES
  (101, 1, 11, 0, 'List 与 Set', 'list-set', 10, 1, 1),
  (102, 1, 11, 0, 'HashMap 原理', 'hashmap', 15, 2, 1),
  (103, 1, 11, 0, 'ConcurrentHashMap', 'concurrent-hashmap', 10, 3, 1),
  (104, 1, 11, 0, '队列与其他', 'queue-and-others', 10, 4, 1);
-- 知识点（java-basics 10：一级 + 二级演示）
INSERT INTO knowledge_node (id, position_id, category_id, parent_id, name, slug, target_count, sort_order, status) VALUES
  (105, 1, 10, 0, '数据类型与运算', 'data-types', 10, 1, 1),
  (110, 1, 10, 105, '装箱与缓存池', 'boxing-cache', 3, 1, 1);
-- 知识点（concurrent 12）
INSERT INTO knowledge_node (id, position_id, category_id, parent_id, name, slug, target_count, sort_order, status) VALUES
  (111, 1, 12, 0, '线程基础', 'thread-basics', 10, 1, 1),
  (112, 1, 12, 0, 'synchronized 与 Lock', 'synchronized-lock', 15, 2, 1),
  (113, 1, 12, 0, 'volatile 与 JMM', 'volatile-jmm', 12, 3, 1),
  (114, 1, 12, 0, '线程池', 'thread-pool', 15, 4, 1),
  (115, 1, 12, 0, 'AQS 与 CAS', 'aqs-cas', 10, 5, 1),
  (116, 1, 12, 0, 'ThreadLocal', 'threadlocal', 5, 6, 1);
-- 知识点（jvm 13）
INSERT INTO knowledge_node (id, position_id, category_id, parent_id, name, slug, target_count, sort_order, status) VALUES
  (121, 1, 13, 0, '内存区域', 'memory-areas', 12, 1, 1),
  (122, 1, 13, 0, '类加载', 'class-loading', 12, 2, 1),
  (123, 1, 13, 0, 'GC 算法与收集器', 'gc-collectors', 18, 3, 1);
-- 知识点（mysql 14）
INSERT INTO knowledge_node (id, position_id, category_id, parent_id, name, slug, target_count, sort_order, status) VALUES
  (131, 1, 14, 0, '索引', 'index', 15, 1, 1),
  (132, 1, 14, 0, '事务与锁', 'transaction-lock', 15, 2, 1);
-- 知识点（redis 15）
INSERT INTO knowledge_node (id, position_id, category_id, parent_id, name, slug, target_count, sort_order, status) VALUES
  (141, 1, 15, 0, '数据结构与应用', 'redis-datatypes', 12, 1, 1),
  (142, 1, 15, 0, '持久化', 'persistence', 8, 2, 1),
  (143, 1, 15, 0, '缓存三大问题', 'cache-problems', 12, 3, 1);
-- 知识点（spring 16）
INSERT INTO knowledge_node (id, position_id, category_id, parent_id, name, slug, target_count, sort_order, status) VALUES
  (151, 1, 16, 0, 'IOC 与 AOP', 'ioc-aop', 12, 1, 1),
  (152, 1, 16, 0, 'Bean 生命周期', 'bean-lifecycle', 10, 2, 1),
  (153, 1, 16, 0, '事务', 'spring-tx', 10, 3, 1);
-- 知识点（distributed 17）
INSERT INTO knowledge_node (id, position_id, category_id, parent_id, name, slug, target_count, sort_order, status) VALUES
  (161, 1, 17, 0, '理论基础', 'distributed-theory', 8, 1, 1),
  (162, 1, 17, 0, '网关与限流', 'gateway-ratelimit', 10, 2, 1);
-- 知识点（mq 18）
INSERT INTO knowledge_node (id, position_id, category_id, parent_id, name, slug, target_count, sort_order, status) VALUES
  (171, 1, 18, 0, '核心概念', 'mq-basics', 10, 1, 1);
-- 知识点（design 19）
INSERT INTO knowledge_node (id, position_id, category_id, parent_id, name, slug, target_count, sort_order, status) VALUES
  (181, 1, 19, 0, '经典场景设计', 'scenario-design', 20, 1, 1);
-- 知识点（frontend）
INSERT INTO knowledge_node (id, position_id, category_id, parent_id, name, slug, target_count, sort_order, status) VALUES
  (201, 2, 21, 0, '盒模型与 BFC', 'box-model-bfc', 10, 1, 1),
  (202, 2, 22, 0, '类型与作用域', 'types-scope', 12, 1, 1),
  (203, 2, 22, 0, '原型与闭包', 'prototype-closure', 12, 2, 1),
  (204, 2, 22, 0, '异步与事件循环', 'event-loop', 15, 3, 1),
  (205, 2, 22, 0, '手写实现', 'handwritten', 8, 4, 1),
  (206, 2, 23, 0, '类型系统', 'ts-type-system', 10, 1, 1),
  (207, 2, 24, 0, '响应式原理', 'reactivity', 12, 1, 1),
  (208, 2, 24, 0, '组件与通信', 'component-communicate', 12, 2, 1),
  (209, 2, 25, 0, '渲染原理', 'browser-render', 10, 1, 1),
  (210, 2, 26, 0, '构建工具', 'build-tools', 10, 1, 1),
  (211, 2, 27, 0, '高频手写题', 'handwriting', 18, 1, 1),
  (212, 2, 24, 0, '组合式 API', 'composition-api', 12, 3, 1),
  (213, 2, 22, 0, 'ES6+ 新特性', 'es6-features', 10, 5, 1);

-- 企业标签（java 岗位）
INSERT INTO tag (id, position_id, name, type, hot_count, sort_order, status) VALUES
  (1, 1, '阿里巴巴', 'enterprise', 0, 1, 1),
  (2, 1, '字节跳动', 'enterprise', 0, 2, 1),
  (3, 1, '美团', 'enterprise', 0, 3, 1);
-- 企业标签（frontend 岗位）
INSERT INTO tag (id, position_id, name, type, hot_count, sort_order, status) VALUES
  (11, 2, '腾讯', 'enterprise', 0, 1, 1),
  (12, 2, '拼多多', 'enterprise', 0, 2, 1);

-- 学习路线（java：两阶段）
INSERT INTO route (id, position_id, name, slug, description, level, est_days, sort_order, status) VALUES
  (1, 1, 'Java 后端 30 天冲刺', 'java-sprint-30', '集合/并发/JVM 三大主线冲刺路线', 3, 30, 1, 1);
INSERT INTO route_stage (id, route_id, name, description, goal, sort_order) VALUES
  (1, 1, '第一阶段：集合与并发', '先攻克集合与并发高频区', '完成本阶段全部题目并标记掌握', 1),
  (2, 1, '第二阶段：JVM 与调优', '内存模型与 GC 实战', '能独立讲清一次 Full GC 排查过程', 2);

-- 专题题单（java）
INSERT INTO collection (id, position_id, name, slug, description, type, sort_order, status) VALUES
  (1, 1, '并发高频 30 题', 'concurrent-hot', '线程池/锁/JMM 高频合集', 'official', 1, 1);
