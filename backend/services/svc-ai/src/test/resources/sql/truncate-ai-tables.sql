-- L2 用例间隔离（06 §3：显式清表；v2t_ai 测试库，@Sql BEFORE_TEST_METHOD 执行）
TRUNCATE TABLE chat_session;
TRUNCATE TABLE chat_message;
TRUNCATE TABLE interview_record;
TRUNCATE TABLE ai_quota_daily;
