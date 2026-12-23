# 易宸商城 v0.35.0 发布说明

> 发布日期：2026-12-23 ｜ schema 仍为 **V31**（无库表变更） ｜ 后端 **926** 单测 ｜ 管理端 **234** / H5 **278** ｜ e2e **25 套 1497 项**

本次是 M42「店铺生命周期治理」：M39 给了 `sys_tenant.expire_at` 这个字段，却没人读它——一家店写了「到期 2026-12-31」会永远营业下去，因为判定只认 `status`，而 `status` 得人去点。这一版把「到期」变成一个**真的会生效**的规则：到点自动停用、到期即视为停用、临期有提醒、续期有入口。

## 一、做了什么

### 1. 到期判定下沉到目录层：缓存事实，不缓存结论

`TenantDirectory.TenantInfo` 增加 `expireAt`，并新增 `active(now)`：`status == 1 && (expireAt == null || expireAt.isAfter(now))`。

关键取舍是**时间判断放在缓存读取之后**：

- 缓存里存的是**事实**（这店的到期时间是几号），不是**结论**（这店现在还能不能用）
- 所以 `enabledShops()` 缓存 `status = 1` 的行，但每次返回前用**当前时钟**过滤一遍；`requireEnabled()` 同样每次现算
- 好处：到期那一刻起，登录、选店、公开店铺列表**立即**拒绝，不用等 60 秒缓存过期，也不依赖定时任务准点跑

一致性上也只留了一个判据：登录（`AuthService` / `MemberAuthService`）、`X-Tenant-Code` 拦截（`OptionalAuthInterceptor`）、公开选店列表与详情全部走 `active()`，不再出现「这里看 status、那里看时间」的第二套逻辑。

### 2. 巡检任务只做一件事：把 status 写实

`TenantExpireTask` 每 `yichen.mall.tenant.expire-check-ms`（默认 10 分钟）扫一次 `status = 1 AND id <> 0 AND expire_at <= now`，逐店条件更新：

```sql
UPDATE sys_tenant SET status = 0 WHERE id = ? AND status = 1
```

- 用条件更新而不是整行覆盖：多实例同时跑，只有真正改到行的那一次才 `invalidate()` 并打日志
- 任务**不是**判定者，只是把「已经失效」这个事实落库，好让管理端列表、跨店看板上的 `status` 与实际一致
- 平台自营 `id = 0` 明确排除；`expire_at` 为空视为长期，永不命中

### 3. 续期：在原到期时间上顺延，默认不替你开门

`POST /api/admin/tenants/{id}/renew` body `{days, enable?}`：

- 起算点是 `max(now, 原到期时间)`——提前续期不会抹掉剩余时间，已过期的店从现在起算
- `days` 1~3650；续期后的到期时间也不得超过「现在 + 3650 天」，防止手滑写进一个世纪
- `enable` 默认 `false`：**只延长到期时间，不改状态**。到期被自动停用的店要不要恢复经营，是人该决定的事，不该被一次续期顺手开门
- 平台自营不可续期（「平台自营店铺长期有效，无需续期」）

### 4. 管理端：临期看得见，续期三步点完

「店铺管理」页：

- legend 增加橙点「即将到期 N」，右上角「仅看即将到期」toggle，直接走 `GET /api/admin/tenants?expiring=true`（阈值在服务端，前后端同一口径）
- 「到期」列拆两行：日期 + 剩余天数（>30 天灰、≤30 天橙、已过期红），长期店铺显示「长期有效」
- 操作列加「续期」，抽屉里给 30 / 90 / 365 快捷档 + 手工天数（1~3650 前端校验）+ 「续期后到期」实时预览 + 「顺带启用」开关
- 空态文案跟着筛选走：临期视图下说「没有即将到期的店铺」，而不是「还没有其他店铺」

「店铺运营」页：

- KPI 增加第 5 张「即将到期店铺」，有临期店时数字标橙并带「去处理 →」，点击直达 `/tenants?expiring=true`
- 排行表给临期店打「N 天后到期」橙色标签；`kpi-grid` 由固定 4 列改 `auto-fit`，窄屏自动折行
- 表格列宽收紧（联系人 / 主数据 / 创建时间），固定操作列不再压住创建时间

### 5. 顺带修掉的三个既有缺陷

1. **公开按编码查店漏判到期**：`GET /api/mall/tenant` 原来只看 `status`，到期但未巡检的店仍能查到。改为统一走 `requireEnabled()`，且返回收敛为 `ShopOptionView`（只 `code/name/platform`）——原先把整个 `TenantInfo` 下发，加了 `expireAt` 后会把运营字段暴露给公开接口。
2. **文档 example 与真实格式不符**：`TenantUpdateRequest.expireAt` 的 `@Schema example` 写的是 `2027-12-31 23:59:59`，但 `LocalDateTime` 只认 ISO 的 `2027-12-31T23:59:59`，照抄示例会拿 500。
3. **长说明被页头按钮压住**：`.yc-page-head` 左侧文案没有安全间距，长说明会顶到右侧按钮下方；补 `padding-right` 后全站受益。

## 二、接口变化

| 接口 | 变化 |
|---|---|
| `GET /api/admin/tenants` | 加 `expiring`（true 只出「未过期且剩余 ≤ 阈值」）；返回项加 `expireDaysLeft` / `expiringSoon` |
| `POST /api/admin/tenants/{id}/renew` | 新增：`{days(1~3650), enable?}`，起算 `max(now, 原到期)` |
| `GET /api/mall/tenant` | 响应收敛为 `{code, name, platform}`；到期/停用/不存在统一 400「店铺不存在或已停用」 |
| `GET /api/admin/dashboard/shops` | 每行加 `expireAt` / `expireDaysLeft` / `expiringSoon`；`total.todos` 加 `expiringShops` |
| 其余 | 不变（登录、选店、`X-Tenant-Code` 语义不变，只是判定多了一个到期条件） |

## 三、设计与取舍

1. **到期不靠任务兜底**：任务可能晚 10 分钟才跑，登录却必须当场拒。所以「能不能用」永远是现算的，`status` 只是给管理端看的事实落库。
2. **只做 30 天一个提醒档**：`yichen.mall.tenant.expiring-days` 可配（`<= 0` 关闭）。两档提醒（30/7）在 Excel 里更好看，在真实运营里更多是噪音。
3. **不做套餐计费 / 账单 / 发票**：到期是能力边界，不是计费系统。
4. **不做邮件短信提醒**：没有消息通道的项目里做通知，只能做出一个「点了没反应」的按钮。
5. **不做试用期与到期数据清理**：前者是套餐语义，后者是数据销毁，都需要单独设计。
6. **续期不改状态**：`enable` 默认 false 是刻意的——续费与开门是两件事，「钱交了但店长跑路」这种店不该被系统自动恢复营业。

## 四、测试

- 后端 925 → **926** 单测：`MallTenantControllerTest` 按新口径重写（4 例，含「到期与停用同一文案」「公开字段不含 `expireAt`/`status`」）；九模块 JaCoCo 门槛全过（整体行 84.4% / 分支 71.9%）。
- 管理端 227 → **234**（`utils/tenant.spec.ts` 6→12：到期文案/配色/天数校验/顺延预览/确认文案；`utils/shopDashboard.spec.ts` 7→8：临期标签与配色）；H5 保持 **278**；两端 lint 与 `vue-tsc --noEmit` build 全绿。
- 新增第 25 套 e2e `scripts/tenant_expire_e2e.py` **56 项**：权限 3、建店与到期写入 11、临期筛选 6、到期即停用 8、续期 11、看板回显 4、**真实巡检任务 12**、清理 1（带 `TENANT_EXPIRE_CHECK_MS=5000` 重建 app、等任务把 `status` 写成 0、续期后恢复）、清理 1 及沿途断言。二十四套 1441 项 → **二十五套 1497 项**。
- 该套会 `docker compose up -d --no-deps --force-recreate app` 两次（带短轮询 / 恢复默认），因此排在 `ci-e2e.sh` 最后；`YICHEN_SKIP_APP_RESTART=1` 可跳过该段。
- 真机（CDP 1440×960@2x）：看板第 5 卡「1」→ 点击携 query 跳店铺管理 → 只剩 shop03（还剩 12 天）→ 续期抽屉预览 30 天 / 90 天 → 提交后 toast 报 90 天、列表退出临期视图。

## 五、其他

- 设计文档 `docs/设计_M42-店铺生命周期治理.md`（12 章，含 §4 五条核心判断、§5 接口契约、§8 验收标准、§9 四步拆分、§11 交付物、§12 实施记录）。
- 无数据库变更：schema 停在 `V31`（`expire_at` 在 M39 的 `V31` 里已建好，本版只是把它用起来）。
- `docker-compose.yml` 透传 `TENANT_EXPIRE_CHECK_MS` / `TENANT_EXPIRING_DAYS`，便于压测与 e2e 覆盖。
- `AGENTS.md`、`docs/ai/{PROJECT,ARCHITECTURE,API}.md`、`README.md`、`CHANGELOG.md`、docs-site 计划与发布页同步更新。
