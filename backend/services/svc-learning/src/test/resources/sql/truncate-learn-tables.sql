-- L2 用例间隔离（06 §3：显式清表；v2t_learn 测试库，@Sql BEFORE_TEST_METHOD 执行）
TRUNCATE TABLE favorite;
TRUNCATE TABLE learn_record;
TRUNCATE TABLE wrong_book;
TRUNCATE TABLE note;
TRUNCATE TABLE review_plan;
TRUNCATE TABLE route_progress;
