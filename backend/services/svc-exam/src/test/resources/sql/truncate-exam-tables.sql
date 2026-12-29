-- L2 用例间隔离（06 §3：显式清表；v2t_exam 测试库，@Sql BEFORE_TEST_METHOD 执行）
TRUNCATE TABLE exam_paper;
TRUNCATE TABLE paper_question;
TRUNCATE TABLE exam_attempt;
TRUNCATE TABLE attempt_answer;
