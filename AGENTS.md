# AGENTS.md — Interview Lab 仓库协作红线

本仓库（`dayinliu/interview-lab`）是 **Interview Lab 的唯一应用代码主仓库**。所有在此工作区工作的 AI Agent 与开发者必须遵守以下规则：

1. **唯一仓库边界（禁止退回旧仓）**
   - 应用代码（`frontend/`、`backend/`、`deploy/`、`docs/`）：只提交并推送到 `https://github.com/dayinliu/interview-lab`。
   - 生产部署流水线与私有题库/运维配置：归属私有仓库 `https://github.com/dayinliu/interview-lab-ops`（`.github/workflows/deploy.yml`）。
   - **禁止**再向已归档的旧仓库 `dayinliu/java-learn` 或旧 v1 代码目录提交、推送或创建 PR。

2. **凭据与密钥红线**
   - 任何真实密码、Token、API Key、JWT Secret、数据库口令**严禁提交到 Git**（包括代码、测试、文档、PR 描述与提交日志）。
   - 管理员默认账号密码等敏感配置仅通过环境变量注入（`BOOTSTRAP_ADMIN_USERNAME` / `BOOTSTRAP_ADMIN_PASSWORD`，兼容 `ADMIN_PASSWORD`），真实值仅存放在被 `.gitignore` 屏蔽的服务器本地 `.env` 或 GitHub Actions Secrets 中。

3. **发布与分支纪律**
   - 变更通过特性分支 + Pull Request 合入 `main`，未经用户明确确认不得直接强制推送 `main` 或私自触发生产发布。
