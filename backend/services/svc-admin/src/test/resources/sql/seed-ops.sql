-- L2 铺底：审计归口历史行 + IMPORT_FAILED 口径样本（真实失败 1 条 / 无错 1 条 / 演练失败 1 条）
INSERT INTO audit_log (actor_id, actor_name, service, action, target_type, target_id, detail, ip, created_at) VALUES
  (9, 'admin', 'svc-user', 'USER_DISABLE', 'user', '5', '{"actorId":9,"actorName":"admin","reason":"测试禁用"}', '127.0.0.1', NOW()),
  (9, 'admin', 'svc-bank', 'IMPORT_RUN', 'import_batch', '1', '{"actorId":9,"actorName":"admin","dryRun":false,"fileCount":1,"inserted":10,"updated":0,"skipped":0,"errors":1}', '127.0.0.1', NOW()),
  (9, 'admin', 'svc-bank', 'IMPORT_RUN', 'import_batch', '2', '{"actorId":9,"actorName":"admin","dryRun":false,"fileCount":1,"inserted":5,"updated":0,"skipped":0,"errors":0}', '127.0.0.1', NOW()),
  (9, 'admin', 'svc-bank', 'IMPORT_RUN', 'import_batch', '3', '{"actorId":9,"actorName":"admin","dryRun":true,"fileCount":1,"inserted":0,"updated":0,"skipped":0,"errors":9}', '127.0.0.1', NOW());

-- 配置覆盖行（O6 更新基线 + 完整种子清单复位）
INSERT INTO sys_config (config_key, config_value, description, updated_by) VALUES
  ('register.enabled', 'false', 'IT 覆盖值', 9),
  ('ai.chat.daily-limit', '20', 'AI 问答日配额默认值', 9),
  ('ai.interview.daily-limit', '3', 'AI 面试日配额默认值', 9),
  ('import.max-questions-per-file', '200', '单文件导入题量上限', 9);
