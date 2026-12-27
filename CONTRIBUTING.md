# 参与 Interview Lab

[返回首页](README.md) · [提交问题](https://github.com/dayinliu/interview-lab/issues/new/choose)

## 题库贡献

纠错时请给出分类、题目标题、存在问题的原句、适用版本和可核验的依据。依据链接放在 Issue 或 PR 中。请用自己的话写题解，避免直接搬运其他题库。

先给出面试现场能讲清的简答，再补充原理、边界和可验证的例子。参见[题库质量标准](docs/07-题库质量标准与扩题方案.md)。

## 本地检查

按改动范围在仓库根目录运行相应命令。数据库集成测试只能连接本地隔离测试库。

```bash
node prototype/tools/self-check.js
node prototype/tools/runtime-smoke.js
(cd backend && mvn -B verify)
```

## 提交变更

Fork 后从 main 新建分支。每个 PR 聚焦一个问题，说明改动前后的行为及测试结果。界面修改请附同一尺寸的前后截图，数据模型修改请说明兼容和回滚方案。请勿提交个人配置、访问令牌、日志、数据库备份或构建产物。
