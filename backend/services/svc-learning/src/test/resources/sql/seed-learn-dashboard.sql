-- L16/L17/L18/L19/L21 聚合口径种子数据（@Sql 合成数据，仅 v2t_learn）
-- user 101：完整学习态（今日+昨日活跃）；user 102：仅复习侧活跃（activeUsers7d 并集=2 人）
INSERT INTO learn_record (user_id, question_id, q_title, q_difficulty, position_code, status, read_count, last_read_at, learned_at, created_at) VALUES
 (101, 901, '题901', 2, 'java', 1, 3, NOW(), NOW(), NOW()),
 (101, 902, '题902', 2, 'java', 2, 1, DATE_SUB(NOW(), INTERVAL 1 DAY), NULL, NOW()),
 (101, 903, '题903', 1, 'java', 1, 1, DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY));

INSERT INTO favorite (user_id, question_id, q_title, q_difficulty, position_code, created_at) VALUES
 (101, 901, '题901', 2, 'java', NOW()),
 (101, 903, '题903', 1, 'java', NOW()),
 (101, 905, '题905', 3, 'frontend', NOW());

INSERT INTO wrong_book (user_id, question_id, q_title, q_difficulty, position_code, wrong_count, resolved, wrong_at) VALUES
 (101, 904, '题904', 3, 'java', 2, 0, NOW());

INSERT INTO note (user_id, question_id, q_title, position_code, content) VALUES
 (101, 901, '题901', 'java', '笔记内容');

INSERT INTO review_plan (user_id, question_id, q_title, q_difficulty, position_code, stage, next_review_at, last_reviewed_at, status) VALUES
 (101, 902, '题902', 2, 'java', 2, NOW(), NOW(), 0),
 (101, 901, '题901', 2, 'java', 3, DATE_ADD(NOW(), INTERVAL 3 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY), 0),
 (102, 906, '题906', 1, 'java', 1, DATE_SUB(NOW(), INTERVAL 2 HOUR), DATE_SUB(NOW(), INTERVAL 1 DAY), 0);

INSERT INTO route_progress (user_id, route_id, stage_id, question_id, done, done_at) VALUES
 (101, 5, 0, 901, 1, NOW()),
 (101, 5, 0, 902, 0, NULL),
 (101, 6, 0, 903, 0, NULL);
