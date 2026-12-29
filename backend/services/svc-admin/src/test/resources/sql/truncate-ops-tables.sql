-- L2 用例间隔离（06 §3：显式清表；v2t_ops 测试库，@Sql BEFORE_TEST_METHOD 执行）
TRUNCATE TABLE audit_log;
TRUNCATE TABLE sys_config;
