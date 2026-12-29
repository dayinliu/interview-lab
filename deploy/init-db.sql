-- =====================================================================
-- lab 本地一键初始化（02 §2/§10，项目规范）：幂等创建 6 个空逻辑库。
-- MySQL 容器首次启动（空数据卷）时由 /docker-entrypoint-initdb.d/ 自动执行；
-- CREATE DATABASE IF NOT EXISTS 保证重复执行不报错（幂等）。
-- 一服务一库（02 §1 设计原则 1）：svc-user→v2_user / svc-bank→v2_bank /
--   svc-learning→v2_learn / svc-exam→v2_exam / svc-ai→v2_ai / svc-admin→v2_ops。
-- 无跨库 FK / 跨库 JOIN（业务层经 Feign + 快照引用，04 DDL 落表时约束）。
-- =====================================================================

CREATE DATABASE IF NOT EXISTS v2_user  DEFAULT CHARACTER SET utf8mb4 DEFAULT COLLATE utf8mb4_general_ci;
CREATE DATABASE IF NOT EXISTS v2_bank  DEFAULT CHARACTER SET utf8mb4 DEFAULT COLLATE utf8mb4_general_ci;
CREATE DATABASE IF NOT EXISTS v2_learn DEFAULT CHARACTER SET utf8mb4 DEFAULT COLLATE utf8mb4_general_ci;
CREATE DATABASE IF NOT EXISTS v2_exam  DEFAULT CHARACTER SET utf8mb4 DEFAULT COLLATE utf8mb4_general_ci;
CREATE DATABASE IF NOT EXISTS v2_ai    DEFAULT CHARACTER SET utf8mb4 DEFAULT COLLATE utf8mb4_general_ci;
CREATE DATABASE IF NOT EXISTS v2_ops   DEFAULT CHARACTER SET utf8mb4 DEFAULT COLLATE utf8mb4_general_ci;
