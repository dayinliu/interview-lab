<div align="center">
  <img src="docs/images/cover.svg" width="100%" alt="Interview Lab — Practice. Explain. Review." />

  <h1>Interview Lab · 技术面试练习平台</h1>
  <p>从一道题开始，练习讲清原理、应对追问，再回到薄弱知识点。</p>

  <a href="LICENSE"><img alt="MIT License" src="https://img.shields.io/badge/license-MIT-167867?style=flat-square" /></a>
  <img alt="Java 17" src="https://img.shields.io/badge/Java-17-c35b25?style=flat-square" />
  <img alt="Spring Boot 3.2.5" src="https://img.shields.io/badge/Spring_Boot-3.2.5-367b37?style=flat-square" />
  <img alt="Spring Cloud" src="https://img.shields.io/badge/Spring_Cloud-2023-387845?style=flat-square" />
  <img alt="MySQL 8" src="https://img.shields.io/badge/MySQL-8-2955a5?style=flat-square" />
  <img alt="Redis 7" src="https://img.shields.io/badge/Redis-7-b63e38?style=flat-square" />

  <p><a href="#preview">界面预览</a> · <a href="#start">本地体验</a> · <a href="#services">运行后端</a> · <a href="docs/02-微服务架构设计.md">架构设计</a> · <a href="CONTRIBUTING.md">参与贡献</a></p>
</div>

Interview Lab 面向准备 Java 后端和前端面试的开发者。你可以按知识点选题，先试着用自己的话作答，再对照速答、实战案例和追问检查遗漏，把薄弱题目加入复习队列。

> **开发进度**　用户端与管理端可离线交互，内含 34 道示例题。后端已搭建网关、公共组件和六个服务骨架。页面使用本地演示数据，登录、AI 对话与评分均为模拟流程，尚未接入业务服务。

<a id="preview"></a>
## 界面预览

[![用户工作台，继续学习、今日复习、薄弱分类与学习路线](docs/images/workbench.png)](docs/images/workbench.png)

| 按岗位、分类和难度筛选 | 对照速答、案例和追问练习 |
| :---: | :---: |
| [![题库中心](docs/images/bank.png)](docs/images/bank.png) | [![题目精讲](docs/images/detail.png)](docs/images/detail.png) |
| **查看运营趋势与待办** | **编辑题解并实时预览** |
| [![运营驾驶舱](docs/images/dashboard.png)](docs/images/dashboard.png) | [![题目编辑器](docs/images/editor.png)](docs/images/editor.png) |

<a id="start"></a>
## 本地体验

[下载源码 ZIP](https://github.com/dayinliu/interview-lab/archive/refs/heads/main.zip) 并解压，双击打开 **`prototype/index.html`**。也可以通过 Git 获取源码。

~~~bash
git clone https://github.com/dayinliu/interview-lab.git
cd interview-lab
~~~

| 页面 | 可以尝试的操作 |
| --- | --- |
| 用户端 · `prototype/user.html` | 点击「游客 · 登录 → 微信扫码 → 模拟手机扫码 → 模拟手机确认登录」，再进入题库查看详细题解 |
| 管理端 · `prototype/admin.html` | 编辑题目、预览题解、模拟批量导入，在[质检工作台](docs/images/qc.png)处理问题 |

无需安装依赖。请使用模拟登录，不要输入真实凭据。详见[演示指南](prototype/README.md)。

<a id="services"></a>
## 运行后端

准备 JDK 17、Maven 3.9 和 Docker Compose。在项目根目录执行以下命令。仅体验界面可跳过此步骤。

```bash
cd backend
mvn -B clean verify
cd ../deploy
cp .env.example .env
# 替换 .env 中的占位值，为数据库、JWT 和管理员分别配置独立的随机值
docker compose config --quiet
docker compose up -d --build
docker compose ps
# 结束本地体验，保留数据卷
docker compose down
```

网关默认监听 8080。检查 [用户服务健康状态](http://localhost:8080/api/user/actuator/health)，正常时应返回 `{"status":"UP"}`。数据库初始化脚本仅创建六个逻辑库。请在隔离的本地开发环境中运行。

## 项目结构

| 目录 | 内容 |
| --- | --- |
| [prototype](prototype/) | 用户端、管理端、主题与交互检查脚本 |
| [backend/common](backend/common/) | 响应格式、鉴权组件、Redis 和服务间契约 |
| [backend/gateway](backend/gateway/) | 统一路由、身份校验、访问控制和请求追踪 |
| [backend/services](backend/services/) | 用户、题库、学习、考试、AI、运营六个服务骨架 |
| [deploy](deploy/) | Docker Compose、镜像构建和数据库初始化 |

## 设计与贡献

[产品规划](docs/01-产品定位与功能矩阵.md) · [架构设计](docs/02-微服务架构设计.md) · [数据模型](docs/04-数据模型设计.md) · [API 契约](docs/05-API契约设计.md) · [题库质量标准](docs/07-题库质量标准与扩题方案.md)

欢迎提交原创题解、交互改进和服务实现。请阅读[贡献指南](CONTRIBUTING.md)和[安全报告说明](SECURITY.md)。项目采用 [MIT 许可证](LICENSE)。
