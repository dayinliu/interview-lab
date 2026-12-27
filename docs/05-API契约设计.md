# API契约设计

> Interview Lab 设计文档。下文包含规划功能，已实现范围见[项目首页](../README.md)。

## 1. 全局约定

- **Base URL**：`http://localhost:8080/api/{svc}/...`（网关 StripPrefix=2，见 02 §3.2）；前端 dev 经 Vite 代理 `/api → 8080`。
- **响应结构 / 错误码 / 分页**：严格遵循 03 §3（envelope、`code=0` 成功、错误码注册表、`{list,total,page,size}`、`page` 从 1 起 / `size` ≤100）。**HTTP 状态码语义化，禁止 200 假成功**。
- **认证头**：`Authorization: Bearer <accessToken>`；服务间只读 `X-User-Id / X-User-Role`（gateway 注入）。
- **内容类型**：`application/json;charset=UTF-8`；导入接口 `multipart/form-data`。
- **幂等约定**：DELETE 类接口一律幂等成功（目标不存在也返回 200）；POST 创建类重复 → 409（对应 x4xx 码）。
- **防枚举**：资源属主校验失败（如访问他人考试）返回 **404** 而非 403。
- **时间格式**：`yyyy-MM-dd HH:mm:ss`（东八区）；日期 `yyyy-MM-dd`。

## 2. 访问控制矩阵（权限边界权威表）

| 权限档 | 判定（gateway 执行） | 覆盖接口 |
|---|---|---|
| 匿名 | 无 Token | 注册/登录/微信系列、岗位/分类/知识点树/题目列表/搜索/路线与题单浏览、`actuator/health` |
| 登录（USER） | access 有效且未在黑名单 | 题目详情、随机抽题、全部 learning、全部 exam（用户面）、全部 ai（用户面）、me 系列 |
| 管理员（ADMIN） | access 有效 + `role=ADMIN` | 全部 `/admin/**` 路径（网关 RoleCheck 强制，服务端二次校验） |
| 服务间 | 仅 compose 内网 | `/internal/**`（网关不路由，绕过即不通） |

## 3. SSE 约定（AI 流式）

- 客户端用 `fetch(POST)` + `ReadableStream` 解析（规避 EventSource 不支持 POST）；
- 事件：`event: delta`（`data: {"text":"增量"}`）→ `event: done`（`data: {…最终结果}`）→ 异常 `event: error`（`data: {"code","message"}`，随后关流）；
- 心跳：每 15s 发 SSE 注释行 `: ping`；客户端中断连接 → 服务端取消上游请求并落库已生成部分；
- AI 语义错误（配额 A5101 / 上游 A5201）在**开流前**判定并以标准 4xx/5xx envelope 返回（不开假流）。

## 4. 服务间 internal 契约约定

- 全部 internal 接口定义在 `api-contract` 模块（Feign Client + DTO），消费方禁止手写 URL；集成测试用 WireMock 桩（06 §3）；
- internal 响应同样走 envelope；调用方 fallback 策略见 02 §6；
- internal 清单随各服务小节末尾列出（标 `internal`）。

## 5. 接口清单

### 5.1 命名与结构说明

- 请求列：`?` 表示可选字段；查询参数均为 camelCase；`PageReq` = `page&size`；响应列仅写 `data` 内容（外层 envelope 省略）。
- VO 命名与字段同 04 DDL 列的 camelCase 映射；快照字段（`qTitle/qDifficulty/positionCode`）在个人数据 VO 中输出为 `title/difficulty/positionCode`。

### 5.2 分页与排序约定

- 默认排序：列表类按 `created_at DESC`（学习数据按业务时间）；题目列表按 `sort_order ASC, id ASC`，带关键词时按全文相关度；
- 排序参数预留 `sort=createdAt|-createdAt`（首版仅白名单字段，非法值 G0101）。

### 5.3 通用错误（所有接口隐含）

`G0101`(400 参数校验) / `G0102`(400 JSON 错误) / `G0201`(401 未认证) / `G5101`(429 网关流控) / `G5301`(503 降级) / `G9901`(500 兜底)；下表仅列接口特有码。

### 5.4.1 账号与认证（svc-user，前缀 `/api/user`）

| # | 接口 | 权限 | 请求 | 响应 data | 特有错误码 |
|---|---|---|---|---|---|
| A1 | `POST /auth/register` | 匿名 | `{username,password,nickname?}` | `{userId}` | U1101 U1102 U2103 U4101* U5101 |
| A2 | `POST /auth/login` | 匿名 | `{username,password}` | `{accessToken,refreshToken,expiresIn,user:{id,username,nickname,role,avatar}}` | U2101* U2102* U5101 |
| A3 | `POST /auth/refresh` | 匿名(Bearer refresh) | — | `{accessToken,expiresIn}` | G0201（refresh 无效/已用） |
| A4 | `POST /auth/logout` | 登录 | — | `null` | —（jti 入黑名单） |
| A5 | `GET /me` | 登录 | — | `{id,username,nickname,role,avatar,createdAt,lastLoginAt}` | — |
| A6 | `PUT /me` | 登录 | `{nickname?,avatar?}` | 同 A5 | — |
| A7 | `PUT /me/password` | 登录 | `{oldPassword,newPassword}` | `null` | U1102 U2101 |
| A8 | `GET /auth/wechat/config` | 匿名 | — | `{mockEnabled}` | — |
| A9 | `POST /auth/wechat/qrcode` | 匿名 | — | `{ticket,qrcodeContent,expireInSeconds}` | U2104 |
| A10 | `GET /auth/wechat/status?ticket=` | 匿名 | ticket | `{state:WAITING\|SCANNED\|CONFIRMED\|EXPIRED,token?,user?}` | — |
| A11 | `POST /auth/wechat/mock/confirm?ticket=` | 匿名（仅 mockEnabled） | ticket | `{state}` | U2104 |
| A12 | `GET /admin/users` | ADMIN | `PageReq&keyword&status?` | `PageVO<UserAdminVO>`（id,username,nickname,role,status,createdAt,lastLoginAt） | — |
| A13 | `PUT /admin/users/{id}/status?status=` | ADMIN | 0/1 | `null` | U3101 |
| A14 | `PUT /admin/users/{id}/role?role=` | ADMIN | USER/ADMIN | `null` | U3101 |
| A15 | `PUT /admin/users/{id}/password` | ADMIN | `{password}` | `null` | U1102 U3101 |
| A16 | `internal` `GET /internal/user/users/batch?ids=` | 服务间 | ids 逗号分隔 | `List<UserRef{id,username,nickname,role,status}>` | — |
| A17 | `internal` `GET /internal/user/stats/summary` | 服务间 | — | `{total,newToday,disabledCount}`（供 svc-admin O1 聚合） | — |
| A18 | `internal` `GET /internal/user/stats/trend?days=30` | 服务间 | `days≤90` | `List<{date,newUsers}>`（供 svc-admin O2 趋势聚合） | G0101 |

### 5.4.2 题库（svc-bank，前缀 `/api/bank`）

| # | 接口 | 权限 | 请求 | 响应 data | 特有错误码 |
|---|---|---|---|---|---|
| B1 | `GET /positions` | 匿名 | — | `List<PositionVO{id,code,name,icon,description,questionCount,questionTarget,status}>` | — |
| B2 | `GET /categories?position=` | 匿名 | position code | `List<CategoryVO{id,slug,name,icon,description,questionCount,questionTarget}>` | B1101 |
| B3 | `GET /knowledge/tree?position=&category=` | 匿名 | — | `List<KnowledgeNodeVO{id,slug,name,level,questionCount,targetCount,children[]}>` | B1101 B3102 |
| B4 | `GET /questions` | 匿名 | `PageReq&position&category&knowledge&tag&enterpriseTag&difficulty&frequency&sort?` | `PageVO<QuestionBriefVO{id,title,difficulty,frequency,tags[],enterpriseTags[],positionCode,categorySlug,knowledgeSlug,viewCount}>`（**匿名/登录同构，均无答案字段**） | B1101 B1102 |
| B5 | `GET /questions/{id}` | **登录** | — | `QuestionDetailVO`：Brief 全字段 + `stem,quickAnswer,deepAnalysis,caseStudy,codeExample,pitfalls,followUps[{question,hint}],versionDiff,related[{id,name,slug}],categoryId`（不含个人学习态，遵循 02 §8 无环原则；详情页由前端并行请求本接口与 `svc-learning` L20） | B2101* B3101* |
| B6 | `GET /questions/random` | 登录 | `count?=5&position?&category?&difficulty?` | `List<QuestionBriefVO>` | B1101 B1102 B3102 |
| B7 | `GET /search` | 匿名 | `q&position?&PageReq` | `PageVO<QuestionBriefVO>`（相关度排序） | G0101(q 为空) |
| B8 | `GET /routes?position=` | 匿名 | — | `List<RouteVO{id,slug,name,description,level,estDays,stageCount,questionCount}>` | B1101 |
| B9 | `GET /routes/{slug}` | 匿名 | — | `{route:RouteVO,stages:[{id,name,goal,items:[QuestionBriefVO]}]}` | B3103 |
| B10 | `GET /collections?position=` | 匿名 | — | `List<CollectionVO{id,slug,name,description,questionCount}>` | B1101 |
| B11 | `GET /collections/{slug}` | 匿名 | — | `{collection,items:[QuestionBriefVO]}` | B3103 |
| B12 | `GET /admin/questions` | ADMIN | `PageReq&keyword&position&category&qStatus&qcStatus` | `PageVO<QuestionAdminVO{id,title,categorySlug,knowledgeSlug,difficulty,frequency,qcStatus,status,qualityScore,updatedAt}>` | — |
| B13 | `GET /admin/questions/{id}` | ADMIN | — | 全字段编辑视图（含 status 为草稿） | B3101 |
| B14 | `POST /admin/questions` | ADMIN | 9 维 + 元数据（04 §5 字段） | `{id}` | B1103* B4101 |
| B15 | `PUT /admin/questions/{id}` | ADMIN | 同 B14 | `null` | B3101 B1103 B4101 |
| B16 | `PUT /admin/questions/{id}/status?status=` | ADMIN | 0/1/2 | `null`（草稿 `2→1` 上架时须满足 `qc_status=1 且 quality_score≥80`，见 07 §5） | B3101 B1103* |
| B17 | `DELETE /admin/questions/{id}` | ADMIN | — | `null`（仅 status≠1 可删） | B3101 B4104* |
| B18 | `POST /admin/import` | ADMIN | multipart `files[]&dryRun?=false` | `{batchId,fileCount,inserted,updated,skipped,errors:[{line,code,message}]}` | B1103 B4102* |
| B19 | `GET /admin/import/batches` | ADMIN | `PageReq` | `PageVO<ImportBatchVO{id,fileName,positionCode,totalCount,insertCount,updateCount,skipCount,errorCount,dryRun,status,createdAt}>` | — |
| B20 | `GET /admin/import/batches/{id}` | ADMIN | — | 同上 + `errorReport:[{line,code,message}]` | B3104 |
| B21 | `GET /admin/qc/issues` | ADMIN | `PageReq&severity&status&rule` | `PageVO<QcIssueVO{id,questionId,ruleCode,severity,detail,status,createdAt}>` | — |
| B22 | `PUT /admin/qc/issues/{id}` | ADMIN | `{status:1\|2}` | `null` | B3104 |
| B23 | `POST /admin/positions` `PUT /admin/positions/{id}` `PUT /admin/positions/{id}/status` | ADMIN | 岗位字段 | `{id}`/`null` | B4105 |
| B24 | `POST /admin/categories` `PUT /admin/categories/{id}` `PUT /admin/categories/{id}/status` `DELETE /admin/categories/{id}` | ADMIN | 分类字段 | 同上 | B1101 B4103* B4105 |
| B25 | `POST /admin/knowledge` `PUT /admin/knowledge/{id}` `DELETE /admin/knowledge/{id}` | ADMIN | 知识点字段（parentId=0 建根） | 同上 | B3102 |
| B26 | `POST /admin/tags` `PUT /admin/tags/{id}` `GET /admin/tags?type=&position=` | ADMIN | 标签字段 | `{id}`/`null`/`List<TagVO>` | B4105 |
| B27 | `POST /admin/routes` `PUT /admin/routes/{id}` `PUT /admin/routes/{id}/status` | ADMIN | 路线字段 | `{id}`/`null` | B3103 B4105 |
| B28 | `POST /admin/routes/{id}/stages` `PUT /admin/routes/stages/{id}` `DELETE /admin/routes/stages/{id}` | ADMIN | 阶段字段 | `{id}`/`null` | B3103 |
| B29 | `POST /admin/routes/stages/{id}/items` `DELETE /admin/routes/stages/items/{id}` | ADMIN | `{questionIds:[…]}`（批量追加） | `{added}`/`null` | B3101 B3103 |
| B30 | `POST /admin/collections` `PUT /admin/collections/{id}` `PUT /admin/collections/{id}/status` `POST /admin/collections/{id}/items` `DELETE /admin/collections/items/{id}` | ADMIN | 同路线模式 | 同上 | B3101 B3103 |
| B31 | `internal` `GET /internal/bank/questions/batch?ids=` | 服务间 | ids | `List<QuestionSnapVO{id,title,difficulty,positionCode,categoryId,categoryName,status}>` | — |
| B32 | `internal` `GET /internal/bank/questions/sample?position=&categoryId?&difficulty?&count=` | 服务间 | — | `List<QuestionSnapVO>`（含 `categoryId,categoryName`，随机抽样，不足时返回全部并附 `short=true`） | — |
| B33 | `internal` `GET /internal/bank/stats/summary` | 服务间 | — | `{questionTotal,byPosition:{java:500,…},pendingQc,blockingQc,draftCount,todayImported}` | — |
| B34 | `internal` `GET /internal/bank/stats/trend?days=30` | 服务间 | `days≤90` | `List<{date,newQuestions}>`（供 svc-admin O2 趋势聚合） | G0101 |

### 5.4.3 学习路线与专题题单 · 进度面（svc-learning，前缀 `/api/learning`；内容面在 5.4.2 B8~B11）

| # | 接口 | 权限 | 请求 | 响应 data | 特有错误码 |
|---|---|---|---|---|---|
| R1 | `GET /routes/{routeId}/progress` | 登录 | — | `{routeId,doneCount,total,stages:[{stageId,doneCount,total}]}` | B3103 |
| R2 | `POST /routes/{routeId}/questions/{questionId}/done` | 登录 | — | `null` | B3103（题目不属于该路线） |

### 5.4.4 学习中心（svc-learning，前缀 `/api/learning`）

| # | 接口 | 权限 | 请求 | 响应 data | 特有错误码 |
|---|---|---|---|---|---|
| L1 | `GET /questions` | 登录 | `PageReq&learnStatus=unlearned\|learned\|reviewing&position?&category?` | `PageVO<QuestionBriefVO+learnStatus>`（本服务按 learn_record 过滤后 Feign 并集，题库多维筛选的「学习状态」联合入口） | L1101 |
| L2 | `GET /favorites` | 登录 | `PageReq&position?` | `PageVO<FavoriteVO{questionId,title,difficulty,positionCode,favoritedAt}>` | — |
| L3 | `POST /favorites/{questionId}` | 登录 | — | `null` | B3101* L4101* |
| L4 | `DELETE /favorites/{questionId}` | 登录 | — | `null`（幂等） | — |
| L5 | `GET /records` | 登录 | `PageReq&status?&position?` | `PageVO<RecordVO{questionId,title,difficulty,positionCode,status,readCount,lastReadAt}>` | L1101 |
| L6 | `PUT /records/{questionId}` | 登录 | `{status:0\|1\|2}` | `null`（**D1 修复：不增 readCount**） | L1101 B3101 |
| L7 | `POST /records/{questionId}/read` | 登录 | — | `{readCount}`（唯一计数入口） | B3101 |
| L8 | `GET /wrong` | 登录 | `PageReq&resolved?=0` | `PageVO<WrongVO{questionId,title,difficulty,wrongCount,wrongAt,resolved}>` | — |
| L9 | `POST /wrong/{questionId}` | 登录 | — | `null`（同步 learn_record.status=2） | B3101 L4102 |
| L10 | `DELETE /wrong/{questionId}?markLearned=true` | 登录 | markLearned 默认 true | `null`（**D3 修复：事务内 resolved=1 + learn_record.status=1/learned_at**；false=仅移出） | B3101 |
| L11 | `GET /notes` | 登录 | `questionId?` 或 `PageReq` | 单题：`{noteId,content,updatedAt}`（无则 404 L3101）；列表：`PageVO<NoteVO>` | L3101 |
| L12 | `PUT /notes/{questionId}` | 登录 | `{content}`（≤5000 字） | `{noteId}`（upsert） | B3101 |
| L13 | `DELETE /notes/{questionId}` | 登录 | — | `null`（幂等） | — |
| L14 | `GET /review/today` | 登录 | — | `{dueCount,items:[{questionId,title,difficulty,stage,lastReviewedAt}]}`（≤50 条） | — |
| L15 | `POST /review/{questionId}/grade` | 登录 | `{rating:0忘\|1模糊\|2掌握}` | `{stage,nextReviewAt,graduated}`（算法：0→stage 重置 1、间隔 1 天并同步 learn_record.status=2；1→stage 不变重复当前间隔；2→stage+1，7 级毕业→learn_record.status=1） | L1102 L3101 |
| L16 | `GET /dashboard` | 登录 | — | `{totalLearned,reviewingCount,wrongOpen,favoriteCount,noteCount,streakDays,heatmap:[{date,count}](90d),trend:[{date,learned,reviews}](30d),categoryRadar:[{categoryId,categoryName,masterRate}]}`（P1 学习图表数据源，前端不二次计算） | — |
| L17 | `GET /workbench` | 登录 | — | `{continueQuestion:{questionId,title}\|null,todayReview:{dueCount},weakCategories:[{categoryId,name,masterRate}],recentFavorites:[FavoriteVO×5],routeProgress:[{routeId,name,doneRate}×3],streakDays,totalLearned}`（P0 工作台） | — |
| L18 | `internal` `GET /internal/learning/summary?userId=` | 服务间 | — | `{learnedCount,streakDays,weakCategories:[{categoryId,name,masterRate}×≤3]}`（svc-ai 面试弱项注入） | — |
| L19 | `internal` `GET /internal/learning/stats/summary` | 服务间 | — | `{activeUsers7d,learnedTotal,todayLearned,wrongTotal,favoriteTotal}` | — |
| L20 | `GET /questions/{questionId}/state` | 登录 | — | `{status:0\|1\|2,readCount,favorited,inWrongBook,hasNote}`（题目详情页个人学习态查询，前端与 B5 并行请求，保证 bank 零依赖 learning） | — |
| L21 | `internal` `GET /internal/learning/stats/trend?days=30` | 服务间 | `days≤90` | `List<{date,learnOps}>`（供 svc-admin O2 趋势聚合） | G0101 |

### 5.4.5 模拟考试（svc-exam，前缀 `/api/exam`）

| # | 接口 | 权限 | 请求 | 响应 data | 特有错误码 |
|---|---|---|---|---|---|
| E1 | `GET /papers` | 登录 | `PageReq&position?` | `PageVO<PaperVO{id,name,mode,totalCount,durationMin,positionCode}>` | — |
| E2 | `POST /papers/{id}/attempts` | 登录 | — | `{attemptId,durationMin,questions:[{questionId,sortOrder,title,difficulty}]}`（题面即开即得；参考答案在交卷报告后可查） | E3101 E4102* E1101 |
| E3 | `GET /attempts/{id}` | 登录（非本人 404） | — | `{attempt:{id,status,score,durationMin,startAt,submitAt},questions:[{questionId,title,difficulty,content,selfRating}]}` | E3101 |
| E4 | `PUT /attempts/{id}/answers/{questionId}` | 登录（非本人 404） | `{content≤3000字}` | `{savedAt}` | E3101 E4101* |
| E5 | `PUT /attempts/{id}/answers/{questionId}/rating` | 登录 | `{selfRating:0\|1\|2}` | `{selfRating}` | E3101 E4101 G0101 |
| E6 | `POST /attempts/{id}/submit` | 登录 | — | `{attemptId,score,ratedCount,unratedCount}`（未评分按 0 计入，报告页可补评） | E3101 E4101 |
| E7 | `POST /attempts/{id}/abandon` | 登录 | — | `{status:ABANDONED}` | E3101 E4101 |
| E8 | `GET /attempts/{id}/report` | 登录 | — | `{score,byCategory:[{categoryId,categoryName,rate}],items:[{questionId,title,selfRating}]}` | E3101 |
| E9 | `GET /attempts` | 登录 | `PageReq&status?` | `PageVO<AttemptBriefVO{id,paperName,status,score,questionCount,startAt,submitAt}>` | — |
| E10 | `POST /admin/papers` | ADMIN | `{name,positionId,mode,config:{durationMin,items:[{categoryId?,difficulty?,count}]}}`（创建即校验题源充足，不足 400 指明缺口） | `{id,totalCount}` | E1101* |
| E11 | `POST /admin/papers/{id}/regenerate` | ADMIN | — | `{questionCount}`（重抽题目，进行中 attempt 不受影响——快照隔离） | E3101 E1101 |
| E12 | `GET /admin/papers` `PUT /admin/papers/{id}` `PUT /admin/papers/{id}/status?status=` `DELETE /admin/papers/{id}` | ADMIN | — | PageVO/`null`（DELETE 有引用 → 409） | E1101 E3101 E4103* |
| E13 | `internal` `GET /internal/exam/stats/summary` | 服务间 | — | `{attemptTotal,todayAttempts,ongoingCount}` | — |
| E14 | `internal` `GET /internal/exam/stats/trend?days=30` | 服务间 | `days≤90` | `List<{date,examAttempts}>`（供 svc-admin O2 趋势聚合） | G0101 |

### 5.4.6 AI 助教与模拟面试（svc-ai，前缀 `/api/ai`）

| # | 接口 | 权限 | 请求 | 响应 | 特有错误码 |
|---|---|---|---|---|---|
| I1 | `GET /model` | 登录 | — | `{model,configured}` | — |
| I2 | `GET /quota` | 登录 | — | `{chat:{used,limit},interview:{used,limit}}` | — |
| I3 | `GET /sessions` | 登录 | `PageReq&type?=CHAT\|INTERVIEW` | `PageVO<SessionVO{id,type,title,questionId,updatedAt}>` | — |
| I4 | `POST /sessions` | 登录 | `{type,questionId?,positionCode?}` | `{sessionId}` | A2101 B3101 |
| I5 | `GET /sessions/{id}/messages` | 登录 | — | `List<MessageVO{id,role,content,createdAt}>` | A3101 |
| I6 | `DELETE /sessions/{id}` | 登录 | — | `null`（幂等，status=0） | A3101 |
| I7 | `POST /chat/stream` | 登录 | SSE；`{sessionId?,questionId?,content≤2000字}` | `delta*→done{sessionId,messageId,chatUsed}` | A1101 A3101 A5101* A5201* |
| I8 | `POST /chat` | 登录 | 同 I7 | `{sessionId,content,chatUsed}`（同步兜底） | 同 I7 |
| I9 | `POST /interview/start` | 登录 | SSE；`{positionCode,difficulty?,rounds?=5}` | `delta*→done{sessionId,interviewId,rounds,firstQuestion}`（一场=1 次面试配额） | A1101 A2101 A5101 A5201 |
| I10 | `POST /interview/{sessionId}/reply` | 登录 | SSE；`{content}` | `delta*→done{round,finished,nextQuestion?}` | A1101 A3101 A5101 A5201 |
| I11 | `POST /interview/{sessionId}/finish` | 登录 | — | `{interviewId,status:SCORING}`（评分异步生成） | A3101 |
| I12 | `GET /interview/{sessionId}/report` | 登录 | — | `{status:SCORING\|DONE,scores?:{dimensions:[{name,score,comment}],overall},summary?}`（前端轮询至 DONE） | A3101 |
| I13 | `GET /admin/quota/config` `PUT /admin/quota/config` | ADMIN | `{chatDailyLimit?,interviewDailyLimit?}` | 配置 VO | G0101 |
| I14 | `internal` `GET /internal/ai/stats/summary` | 服务间 | — | `{todayCalls,todayTokens,activeSessions}` | — |
| I15 | `internal` `GET /internal/ai/stats/trend?days=30` | 服务间 | `days≤90` | `List<{date,aiCalls}>`（供 svc-admin O2 趋势聚合） | G0101 |

### 5.4.7 管理运营（svc-admin，前缀 `/api/admin`；各服务 /admin 接口索引见 5.4.1~5.4.6）

| # | 接口 | 权限 | 请求 | 响应 data | 特有错误码 |
|---|---|---|---|---|---|
| O1 | `GET /dashboard/overview` | ADMIN | — | `{users:{total,newToday},bank:{total,byPosition,pendingQc},learning:{activeUsers7d,learnedTotal},exam:{attemptTotal,todayAttempts},ai:{todayCalls},qc:{blocking}}`（六卡指标） | — |
| O2 | `GET /dashboard/trend?days?=30` | ADMIN | — | `[{date,newUsers,newQuestions,learnOps,aiCalls,examAttempts}]`（聚合 A18/B34/L21/I15/E14 五服务 internal 趋势） | G0101(>90) |
| O3 | `GET /dashboard/todos` | ADMIN | — | `[{type:QC_BLOCKING\|IMPORT_FAILED\|DRAFT_PENDING,count}]` | — |
| O4 | `GET /audit-logs` | ADMIN | `PageReq&action?&actorId?` | `PageVO<AuditLogVO{id,actorName,service,action,targetType,targetId,detail,ip,createdAt}>` | — |
| O5 | `GET /configs` | ADMIN | — | `List<ConfigVO{configKey,configValue,description,updatedAt}>` | — |
| O6 | `PUT /configs/{key}` | ADMIN | `{value}` | `null` | O3101 O4101 G0101 |
| O7 | `internal` `POST /internal/ops/audit` | 服务间 | `{service,action,targetType?,targetId?,detail?,ip?}` | `null`（异步归口，失败不重试） | — |

## 6. 契约演进记录（活页节）

| 日期 | 变更 | 影响方 | 提出人 |
|---|---|---|---|
| 2026-12-27 | 初版全量契约草案（P0 + 精选 P1 + 管理与 internal 契约，共 111 条契约项 / 133 个 HTTP 端点） | — | arch-docs / Lead R1 整改 |
