-- L2 用例间隔离（06 §3：显式清表；v2t_bank 测试库，@Sql BEFORE_TEST_METHOD 执行）
TRUNCATE TABLE position;
TRUNCATE TABLE category;
TRUNCATE TABLE knowledge_node;
TRUNCATE TABLE question;
TRUNCATE TABLE tag;
TRUNCATE TABLE question_tag;
TRUNCATE TABLE import_batch;
TRUNCATE TABLE qc_issue;
TRUNCATE TABLE route;
TRUNCATE TABLE route_stage;
TRUNCATE TABLE route_stage_item;
TRUNCATE TABLE collection;
TRUNCATE TABLE collection_item;
