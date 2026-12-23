# 易宸商城 YiChen Mall v0.36.0

> 发布日期：2026-12-23 ｜ 里程碑：M43 店铺数据隔离审计
> 无库表变更（schema 停在 `V31`），无新增接口，无破坏性变更

## 这一版在做什么

M39 引入租户行级隔离、M40 让买家能选店、M41 给了跨店看板、M42 让到期真的生效。四步下来，「一个进程服务多家店」这件事已经跑通了，但隔离的**正确性**一直靠人记：

- 25 套 e2e 里只有 4 套碰过子店，覆盖 254/1497 ≈ 17%；
- 租户条件由 MyBatis-Plus 插件追加，业务代码里却还留着几处手拼 `tenant_id`；
- 「哪些表可以不带租户」「唯一键要不要带租户」「公开接口能下发哪些字段」这些口径只写在 AGENTS.md 的一句话里，没有任何代码级守门。

所以 M43 不加功能，只做一件事：**把隔离从「约定」变成「会失败的测试」**。

## 五条硬契约（R1~R5）

沉淀在 `docs/ai/ARCHITECTURE.md` 的「隔离契约与静态门禁（M43）」一节：

| 契约 | 内容 |
|---|---|
| **R1** | 业务 SQL / QueryWrapper 不写 `tenant_id`，也不写 `DEFAULT_TENANT_ID`；取值一律 `TenantContext.getTenantId()` |
| **R2** | 上下文生命周期必须成对（入口 set、`afterCompletion` clear）；非请求线程必须 `TenantContext.call/run` 包住，定时任务遍历 `enabledTenantIds()` 逐店跑 |
| **R3** | `/api/mall/**` 只读、只出非运营字段；跨店列表只对 `tid = 0` 开放 |
| **R4** | 平台级表极小化：只有 `sys_tenant` 与 `flyway_schema_history` 进忽略表；新业务表必须带 `tenant_id`；禁止 `@InterceptorIgnore` |
| **R5** | 唯一键分两类：「同店唯一」必须含 `tenant_id`；「全局唯一」（单号）可不带，但生成器必须自带防撞 |

## 一个被实测推翻的判断

M39 时 `SpuService` 的价格表达式里手拼了 `AND i.tenant_id = ?`，注释写着「子查询不在租户插件的改写范围内」。

这版用 MySQL general log 抓了真实 SQL 来验证：

```sql
-- GET /api/mall/spus?minPrice=1&maxPrice=9999&pageSize=3
... WHERE i.sku_id = s.id AND i.tenant_id = 0 AND i.tenant_id = 0 ...
```

同一个条件出现了两次——`TenantLineInnerInterceptor` 会改写语句里的**每一张表，包括相关子查询与 JOIN**。原注释是误判，手拼纯属冗余，而且让「租户条件只有一个来源」这条契约失去意义。

于是 P1-1 从「把 `long` 改成 `#{tenantId}` 参数化」升级为**直接删掉手拼**，完全交给插件。

## 4 条静态门禁（`TenantIsolationRulesTest`）

放在 `yichen-mall-server`，`mvn verify` 不通过就直接构建失败：

1. 禁止手写 `.eq(*::getTenantId)` —— 白名单只有登录/选店两条链路（`AuthService`、`MemberAuthService`）
2. 禁止 `DEFAULT_TENANT_ID` —— 白名单 7 个租户本体类（`TenantContext`、`TenantDirectory`、`JwtUtil`、`TenantService`、`TenantExpireTask`、`MallTenantController`、`CartService`）
3. 禁止 `@InterceptorIgnore` —— 当前 0 命中
4. 每个 `CREATE TABLE` 必须含 `tenant_id` —— 扫 31 个迁移脚本后只有 `sys_tenant` 例外（正是唯一平台级表）

白名单**集中写在测试类里**，这是设计意图：绕过隔离契约必须留下一次显式修改，review 时天然可见。

门禁本身做过反向验证：临时在 `SpuService` 里植入一行 `DEFAULT_TENANT_ID`，测试立刻红并指出文件名与行号；已恢复。

## 第 26 套回归：店铺数据隔离

新增 `scripts/tenant_isolation_e2e.py`（**80 项**，A~I 九段）。手法只有一句：**同一件业务在甲店做一遍，然后拿乙店的令牌去取——取到就是越权。**

| 段 | 内容 | 项数 |
|---|---|---|
| A 准备 | 建甲乙两店、各自 bootstrap 建在售商品、令牌 `tid` 各绑本店 | 7 |
| B 商品 | A 管理端/公开列表可见，B 与平台都不可见；B 令牌、B 选店头查 A 商品详情都查不到 | 9 |
| C 买家购物车 | 同手机号两店各注册（两条不同 id）、令牌 `tid` 压过 `X-Tenant-Code`、A 加购后 B 购物车为空、同一 clientId 两店游客身份购物车隔离 | 14 |
| D 订单 | A 单只有 A 管理端可见；B 与平台管理端都不含；B 令牌直查被拒；B 会员订单列表为空 | 9 |
| E 售后 | A 售后单只有 A 可见；B 令牌直查被拒；B 会员跨店申请被拒 | 6 |
| F 运营配置 | 券/满减/运费/签到/评价奖励/售后原因/会员等级各改 A 一处，逐项断言 B 仍是种子值；会员列表按店隔离 | 20 |
| G 平台面 | 子店读店铺列表、跨店看板、别家 bootstrap、改别家资料一律 403 | 5 |
| H 上下文 | 带令牌时选店头被忽略、`plat` 与不传等价、停用店公开接口统一 400 | 5 |
| I 清理 | 先经 API 停用（让 60s 缓存失效）再按 `tenant_id` 删 27 张从表 | 2 |

## 顺手修掉的一个脚手架脆弱点

首轮全量回归在「多店铺入口」套红了，报 `清理后公开列表不再含 e2e 店铺`。

原因不是产品缺陷：`shop_entry_e2e` 清理时直接 `DELETE FROM sys_tenant`，紧接着断言公开列表不含该店，而 `TenantDirectory` 有 60s 本地缓存，直接把已删的店又吐了回来。修法是删之前先经 API 停用一次触发 `invalidate()`；新脚本同一处也按这个顺序写。

## 测试与验收

| 项 | 结果 |
|---|---|
| 后端单测 | 926 → **930**（新增 4 条静态门禁） |
| 覆盖率 | 行 **84.4%** / 分支 **71.9%**（九模块 JaCoCo 门槛全过） |
| 管理端 / H5 | 234 / 278（本版无前端改动） |
| e2e | 25 套 1497 项 → **26 套 1577 项**，`bash scripts/ci-e2e.sh` 全绿 |
| 受影响的既有回归 | `mall_e2e` 64/64、`flash_sale_e2e` 57/57、`favorite_e2e` 47/47（价格表达式改动覆盖面） |

## 明确不做

行级角色权限、schema-per-tenant、跨店迁移/合并/会员通、审计日志、上传目录按租户隔离（只有新增与公开读、无删除/列举接口，隔离没有收益）。

## 升级说明

无库表变更、无接口变更，直接替换镜像即可。

## 文档

- 设计文档：`docs/设计_M43-店铺数据隔离审计.md`（十二节：审计方法、五条契约、审计结论与待修清单、静态规则选型、接口契约、验收、四步拆分、风险与回滚、交付物）
- 架构契约：`docs/ai/ARCHITECTURE.md` → 「隔离契约与静态门禁（M43）」R1~R5
- 变更日志：`CHANGELOG.md` 的 `[0.36.0]` 条目
