-- L2 用例间隔离（06 §3：显式清表；v2t_user 测试库，@Sql BEFORE_TEST_METHOD 执行）
TRUNCATE TABLE sys_user;
TRUNCATE TABLE user_login_log;
TRUNCATE TABLE user_avatar;
