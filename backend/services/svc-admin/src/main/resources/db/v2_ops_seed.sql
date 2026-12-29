-- v2_ops 系统配置默认种子（幂等：INSERT IGNORE，重复启动/重复执行零副作用）
-- 键清单与 04 §3.6 sys_config COMMENT 对齐；svc-ai/svc-user 的运行时生效值
-- 在各自服务内（一服务一库），此处为中心配置存档视图（O5/O6 管理入口）。
INSERT IGNORE INTO sys_config (config_key, config_value, description) VALUES
  ('register.enabled', 'true', '注册功能开关（svc-user 消费；false → U2103）'),
  ('ai.chat.daily-limit', '20', 'AI 问答日配额默认值（svc-ai 运行时配置的存档视图，04 §3.5）'),
  ('ai.interview.daily-limit', '3', 'AI 模拟面试日配额默认值（同上）'),
  ('import.max-questions-per-file', '200', '单文件导入题量上限（svc-bank F3 检查基线）');
