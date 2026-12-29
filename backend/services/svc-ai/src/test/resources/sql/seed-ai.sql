-- L2 统计类用例铺底（I14/I15 趋势与汇总；历史行跨日期，今日行由用例自造保证时区稳定）
-- 会话：用户 1 一个进行中 CHAT 会话 + 一个历史 INTERVIEW 会话（昨日创建）
INSERT INTO chat_session (id, user_id, type, title, question_id, position_code, status, created_at, updated_at) VALUES
  (101, 1, 'CHAT', 'HashMap 扩容机制', NULL, NULL, 1, NOW(), NOW()),
  (102, 1, 'INTERVIEW', '模拟面试·java', NULL, 'java', 2, DATE_SUB(NOW(), INTERVAL 1 DAY), NOW());

-- 消息：昨日 3 条 assistant（3 次调用，0 token）+ 今日 1 条 assistant（120+80=200 token）
INSERT INTO chat_message (id, session_id, role, content, prompt_tokens, completion_tokens, created_at) VALUES
  (1, 102, 'user', '开始面试', NULL, NULL, DATE_SUB(NOW(), INTERVAL 1 DAY)),
  (2, 102, 'assistant', '请介绍线程池核心参数', 50, 60, DATE_SUB(NOW(), INTERVAL 1 DAY)),
  (3, 101, 'assistant', 'HashMap 扩容……', 30, 40, NOW());

-- 面试报告：已完成（scores 非 NULL → DONE），供 I12 直读
INSERT INTO interview_record (id, session_id, user_id, position_code, difficulty, rounds, plan, scores, summary, finished_at, created_at) VALUES
  (10, 102, 1, 'java', 2, 2,
   '[{"round":1,"topic":"线程池","angle":"核心参数"}]',
   '{"dimensions":[{"name":"知识深度","score":80,"comment":"参数理解到位"},{"name":"表达结构","score":70,"comment":"条理可再清晰"},{"name":"技术广度","score":75,"comment":"关联知识面中等"},{"name":"问题解决","score":85,"comment":"场景拆分合理"}],"overall":78}',
   '整体表现良好，建议补充实践案例。', NOW(), DATE_SUB(NOW(), INTERVAL 1 DAY));
