-- =====================================================================
-- lab 本地一键初始化（02 §2/§10，项目规范）：幂等创建 6 个空逻辑库。
-- MySQL 容器首次启动（空数据卷）时由 /docker-entrypoint-initdb.d/ 自动执行；
-- CREATE DATABASE IF NOT EXISTS 保证重复执行不报错（幂等）。
-- 一服务一库（02 §1 设计原则 1）：svc-user→lab_user / svc-bank→lab_bank /
--   svc-learning→lab_learn / svc-exam→lab_exam / svc-ai→lab_ai / svc-admin→lab_ops。
-- 无跨库 FK / 跨库 JOIN（业务层经 Feign + 快照引用，04 DDL 落表时约束）。
-- =====================================================================

CREATE DATABASE IF NOT EXISTS lab_user  DEFAULT CHARACTER SET utf8mb4 DEFAULT COLLATE utf8mb4_general_ci;
CREATE DATABASE IF NOT EXISTS lab_bank  DEFAULT CHARACTER SET utf8mb4 DEFAULT COLLATE utf8mb4_general_ci;
CREATE DATABASE IF NOT EXISTS lab_learn DEFAULT CHARACTER SET utf8mb4 DEFAULT COLLATE utf8mb4_general_ci;
CREATE DATABASE IF NOT EXISTS lab_exam  DEFAULT CHARACTER SET utf8mb4 DEFAULT COLLATE utf8mb4_general_ci;
CREATE DATABASE IF NOT EXISTS lab_ai    DEFAULT CHARACTER SET utf8mb4 DEFAULT COLLATE utf8mb4_general_ci;
CREATE DATABASE IF NOT EXISTS lab_ops   DEFAULT CHARACTER SET utf8mb4 DEFAULT COLLATE utf8mb4_general_ci;
