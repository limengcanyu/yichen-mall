# v0.85.0 · 定时任务运行台账（跑没跑、失败没、影响几单、能不能手动补一次）

> 易宸商城 v0.85.0 ｜ 2027-01-01 ｜ M88

## 一句话

四个 `@Scheduled` 任务此前只在「有影响时」打一行 info 日志——本版把「跑没跑 / 失败没 / 影响几单 / 手动补一次」做成一页可查可操作的台账，**任务本体一行不改、不引调度框架**。

## 这个版本解决什么

关单、自动确认收货、售后超时关闭、店铺到期停用，这四个任务每分钟到每分钟六十分钟各跑一轮，但它们的存在感只有两种：要么在日志里安静地空跑，要么在真有影响时打一行 `info`。于是有三件事长期无解：

- **跑没跑**——容器重启后是否还在跑？这台实例的任务有没有被配置关掉（`check-interval-ms <= 0`）？
- **失败没**——抛了异常会怎样？`@Scheduled` 里抛出的运行时异常只会进日志，第二天发现「该关的单没关」，无从判断是没跑到还是跑失败。
- **影响几单**——日志滚走了就没了；「今天关了几单」只能去 `oms_order.cancel_time` 里数。
- **能不能手动补一次**——M86 给售后超时做了「预览 + 执行」两端点，其余三个任务没有对等能力；线上要立刻关掉一批超时单，只能等下一个 60 秒。

本版补的是**可见性与可操作性**，不是调度能力：不引 Quartz / XXL-Job / ShedLock，不做跨实例互斥（多实例各跑各的，靠任务本体幂等），不改任何业务逻辑。

## 两张表，口径各管一段

| 表 | 写入时机 | 用途 |
| --- | --- | --- |
| `sys_job_state` | **每次执行**都 upsert（四行，一任务一行） | 最近一次完整快照 + `total_runs / failed_runs / consecutive_failures` |
| `sys_job_run` | **手动触发 / 执行失败 / 影响数 > 0** 三条件之一才写 | 「有事的那几次」流水，给人看，也给人导出 |

为什么必须两张：三个轮询任务每分钟各一轮，全量落库一天 **4320 行**、一年 158 万行，其中 99% 是空跑。但**流水的行数不能拿来算成功率**——空跑成功不写流水，按行数算会把「跑了一千次全空跑」显示成 100% 失败。成功率只认 `sys_job_state` 的累计计数，这条写进了表注释、设计文档第 1 节与页面口径小字。

两条建表约定照既有习惯：`uk_job_state_code(tenant_id, task_code)` 是「一任务一行」的业务约束、state 行永不逻辑删；`sys_job_run` **不建唯一键**（同秒多次触发是正常现象），两个索引都以 `tenant_id` 打头（否则租户插件追加的 `tenant_id = ?` 用不上索引，M39/M43 的坑）。

## 关键口径（只有一处实现）

| 项 | 口径 |
| --- | --- |
| 任务编码 | `ORDER_TIMEOUT` 订单超时关单 / `AUTO_CONFIRM` 自动确认收货 / `REFUND_TIMEOUT` 售后超时关闭 / `TENANT_EXPIRE` 店铺到期停用，中文名与展示顺序只在 `JobCodes` |
| 执行范围 | 前三个 `TENANT`（逐启用租户各跑一次）；`TENANT_EXPIRE` 是 `GLOBAL`（全局一次，`tenantCount` 恒为 1） |
| 重入保护 | 按 code 的 `ReentrantLock.tryLock`，**只做同实例内**；抢不到报「任务正在执行中，请稍后重试」 |
| 运行中状态 | **不落库**：崩溃 / 被 kill 表现为 `last_started_at` 比 `last_finished_at` 新或后者为空，页面黄标「未完成」 |
| 耗时 | `System.nanoTime()` 差值（不受时钟回拨影响） |
| 失败 | 异常只落台账不外抛（`@Scheduled` 里再抛也没人接）；`error` = `异常简名: message` 截 500 字符，成功后清空且 `consecutive_failures` 归零 |
| operator | 手动取 `LoginContext` 用户名，定时与无登录态一律 `system` |
| 手动触发 | 逐店铺任务**只跑当前店铺**；`TENANT_EXPIRE` **仅平台超管**（子店 403「仅平台超管可手动执行该任务」），且执行始终全局 |
| 统计区间 | `days` 只认 1 / 7 / 30，其它值回落 7（看板 `DashboardRange` 同习惯），只影响流水统计不影响卡片 |

## 接口

```
GET  /api/admin/job-runs/summary?days=
GET  /api/admin/job-runs?[taskCode=][status=][triggerType=][days=][pageNo=][pageSize=]
POST /api/admin/job-runs/{taskCode}/run
GET  /api/admin/job-runs/export?[taskCode=][status=][triggerType=][days=]
```

- `summary` 返回 `cards[]`（固定四条，未跑过给空卡 `hasRun=false`、`successRate=null` 不除零）+ `stats{days,runs,failures,affected}` + `generatedAt`
- 列表按 `startedAt desc, id desc` 分页；`taskCode` 未知报 `code 1000 ·「未知的任务编码」`；`status` / `triggerType` 只认 2/3、1/2，越界**视为不筛选**（不报错）
- `run` 返回 `JobResult`（`taskCode/taskName/triggerType/status/startedAt/finishedAt/durationMs/tenantCount/affectedCount/detail/error`）；**执行失败也按 HTTP 200 返回**，`status=3` 带 `error` 由页面展示
- `export` 是 `text/csv;charset=UTF-8` + BOM + `attachment`，**10 列** `startedAt,taskCode,taskName,triggerType,status,durationMs,tenantCount,affectedCount,operator,message`（枚举写中文、失败行 `message` 前缀「失败: 」），超 20000 行拒绝「导出行数超过 20000 行，请缩小时间范围后再导出」

## 管理端

- 新页 `#/job-runs`「定时任务」（`Clock` 图标，菜单在「导出中心」前）
- 汇总条：区间 / 有事流水 / 其中失败 / 累计影响单数 / **成功率口径小字**（「成功率只看累计执行次数（含空跑成功）；流水只记有事的那几次，不能用它算成功率」）
- 四张任务卡：范围 tag、状态 tag（未运行 / 未完成 / 失败 / 成功）、最近执行 + 耗时 + 店铺数 + 影响数、累计运行 / 失败 / 连续失败、成功率进度条、摘要或失败原因、「**立即执行**」（全局任务旁注「全局任务仅平台超管可手动执行」，子店点了会拿到 403 文案）
- 二次确认：`将立即执行「X」一次（只跑当前店铺，不会动别的店）。任务本身幂等，重复执行不会重复处理同一单。`
- 流水卡：1/7/30 区间 + 任务 / 结果 / 触发三段筛选 + 六列表格（**「开始时间 + 操作人」合成一列两行**，省一列宽度）+ 分页；空态文案「本期没有手动执行、失败或有影响的记录」
- `utils/jobRuns.ts` 七个纯函数（`shortMoment / unfinished / rateText / scopeText / triggerText / statusText / messageText`）+ 15 例单测

## 顺手修掉的真实缺陷

**流水分页缺少排序**：`page()` 只把筛选条件塞进 wrapper，`order by started_at desc, id desc` 原来只写在导出里。结果列表看起来是「有事流水」，顺序却是插入序，`pageNo` 翻页在同秒多条时还会重复或漏行。抽出 `orderedWrapperOf` 让列表与导出共用同一排序，补 `pageOrdersByStartedAtDesc` 单测守住（单测环境要 `TableInfoHelper.initTableInfo` 才解析得出 Lambda 列名，否则 `getSqlSegment()` 抛 `can not find lambda cache`）。

第 62 套 e2e 首次运行即抓到这条（`[FAIL] 列表按开始时间倒序`），是本套最有价值的一条断言。

**平台超管判定被写了两份**：`JobRunner` 手动触发闸门直接比较 `TenantContext.getTenantId() != TenantContext.DEFAULT_TENANT_ID`，与 `TenantService.requirePlatformAdmin` 撞车，全量 verify 时被 `TenantIsolationRulesTest.rule2NoHardCodedPlatformTenant` 拦下（契约 R1：业务代码不得硬编码平台自营租户）。判定收口到 `TenantContext.requirePlatformAdmin(message)` 一处，`TenantService` 的同名方法改为转发——白名单文件没有增加，framework 也不必反向依赖 server。

**第 62 套 e2e 依赖了一个不存在的演示子店**：`job_run_e2e.py` 用 `YICHEN_SHOP_CODE=yunqi` 登录验证「子店跑全局任务 403」，而 `yunqi` 只是开发库里遗留的演示店——CI 的干净库上没有它，全量回归跑到第 62 套直接 `登录失败（admin / yunqi）：400 店铺不存在或已停用`，本轮 CI 的 `E2E regression` 因此红，本地单跑却一直是绿的（库里留着那个店）。改成**脚本自备子店**：`GET /api/admin/tenants` 里找 `job88`，没有就 `POST` 建（顺带建店长账号），已停用就置回启用，清场保留不删（店铺编码唯一且创建后不可改）。修后在「`down -v` 干净卷 + 只灌演示商品」的环境里重跑，**90/90 全绿**。

## 验收

- 后端 **2188** 单测（新增 33 例：`JobRunRecorderTest` 7 / `JobRunnerTest` 10 / `JobRunServiceTest` 11 / `AdminJobRunControllerTest` 4 / `TenantExpireTaskTest` 1），行覆盖与分支覆盖仍过 JaCoCo 门槛
- 管理端 lint / `vue-tsc --noEmit` / vitest **915** / build 四项全绿
- 第 62 套 `scripts/job_run_e2e.py` **90 项**本地全绿：四卡顺序与成功率自洽、手动触发留痕（空跑也写）、`created_at` 前移 45 分钟造超时单→订单转 4 且锁定库存回补、`ship_time` 前移 11 天造待确认单→订单转 3、子店跑全局任务 403 且不写流水、未知编码与越界参数、导出 10 列 + BOM + 行数与列表 total 相等、清场把订单 / 库存 / 流水条数断回基线
- 真机：`sys_job_state` 四行随任务推进增长、`sys_job_run` 空跑 0 行；手动跑售后超时返 `status=2 / tenantCount=1 / durationMs=15`；子店 `yunqi` 触发 `TENANT_EXPIRE` 拿到 403 文案；导出文件名 `job-runs-20270101-1330.csv`

## 升级注意

- `V64` 只建两张新表，不改任何业务表；四个任务的**行为与配置项完全不变**（`yichen.mall.order.*` / `yichen.mall.after-sale.*` / `yichen.mall.tenant.expire-check-ms`）
- 台账不是全量执行日志：日常排查看卡片（最近一次 + 累计），**流水里没有空跑记录是设计如此**
- 多实例部署时每个实例各自跑任务（互斥未做），台账按实例各写各的——跨实例的「谁跑过」需要外部日志聚合，本版不做
