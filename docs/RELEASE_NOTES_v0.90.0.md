# v0.90.0 · 站内通知中心（买家五个关键节点，一条消息都不再漏）

> 易宸商城 v0.90.0 · 2027-01-02

## 一句话

买家最在意的五件事——**支付成功、已发货、退货待寄回、退款到账、换货已补发**——此前只改一个状态字段就结束了，买家不主动刷新订单详情根本不会知道发生了什么。本版把这五个节点落成**一条消息一行**，买家在 H5「消息」页按「全部 / 交易 / 售后 / 会员」筛着看、点开即已读、角标实时归零；管理端多一张**只读台账**，回答「这条消息到底发没发出去、发给谁、对方读了没」。

## 为什么做

- 交易链路的「状态变更」和「通知买家」此前是同一件事：改完状态就完事。于是**发货之后买家只能靠猜**，退货同意后「7 天内寄回」这种带期限的约定，只能靠买家自己记住。
- 拆包裹发货（M20）之后尤其模糊：一单可以发多次，买家分不清「还剩几件没发」；售后多张单（M12/M15/M18）并行时，更不知道哪张走到了哪一步。
- 管理端此前**没有任何落点**能核对通知：客服接到「我没收到发货通知」，只能翻订单状态猜。

## 怎么用

1. **买家 H5**「我的」→「消息通知」入口（带未读数小红点）：四类 pill（全部 / 交易 / 售后 / 会员）+「只看未读」开关；卡片带分类色签、未读红点与左侧蓝条、事件名、单号、相对时间；点卡片即标已读，「全部已读」一次清空。
2. **接口**：`GET /api/member/notices`（`category`、`unreadOnly`、`page`、`size` ≤ 100）、`GET /api/member/notices/unread-count`（返回 `{total, trade, aftersale, member}`，字段名就是 `aftersale`）、`POST /api/member/notices/{id}/read`、`POST /api/member/notices/read-all`（返回实际更新条数）。
3. **管理端**「消息通知」页（菜单在「系统」组，权限点 `system:view`）：六格统计条（区间 / 总量 / 未读 / 已读率 / 收件会员数）+ 台账表（时间、分类、事件、收件会员、标题、业务单号、状态、读于）；抽屉看完整正文；筛选支持 `memberId`、`memberKeyword`（手机号/昵称模糊搜）、`type`、`bizNo`、`read`、`days`（只认 1/7/30/90，默认 7）。
4. **管理端不发通知**：它是纯只读台账。写入口只有那五个业务节点，避免「人工补发」把台账和真实业务脱节。

## 五个触发点

| 事件码 | 分类 | 触发位置 | 发给谁 / 什么时候发 |
| --- | --- | --- | --- |
| `ORDER_PAID` | 交易 | `PaymentService.confirm`（积分结算之后） | 支付成功，含实付金额 |
| `ORDER_SHIPPED` | 交易 | `OrderService.ship` 的 `1→2` 分支（写包裹之后） | 仅**首发**发货，追加包裹不重发 |
| `REFUND_WAIT_RETURN` | 售后 | `RefundService.approve`（退货 / 换货转待寄回之后） | 带「N 天内寄回」期限，N 取 `return-timeout-days` |
| `REFUND_DONE` | 售后 | `RefundService.approve`（仅退款直接结算）/ `receive`（退货收货结算） | 退款到账，含金额 |
| `EXCHANGE_RESHIPPED` | 售后 | `RefundService.reship`（差价结算之后） | 换货补发，含新运单号 |

## 实现要点

- **消息是旁路，不能拖累交易**：必须在业务状态流转**成功之后**才发（条件更新 0 行直接 `return`），用 `REQUIRES_NEW` 独立事务 + 内部 try/catch 只 `warn`。**不用 `@Async`**——`TenantContext` / `LoginContext` 都是 `ThreadLocal`，异步线程里拿不到租户，会写到错的 `tenant_id`。
- **幂等靠状态流转，不建去重表**：支付回调重放走 `markSuccess` 的 0 行分支；拆包裹只有 `shipOrder` 成功那次（`1→2`）发「已发货」，追加包裹只插包裹行、不发消息。
- **收件人只有注册会员**：`member_id` 就是 `ums_member.id`；游客的 `userId` 是稳定负数，`memberIdOf` 判 `<= 0` 直接丢弃，连会员表都不查。
- **文案集中一处**：`NoticeTemplates` 是标题与正文的唯一实现，标题 ≤ 64 / 正文 ≤ 255，按 Unicode 码点截断补 `…`（不用 `String.length`，否则 emoji 会被切半）。
- **台账要 join 会员**，所以查询服务 `AdminNoticeQueryService` 放在 member 模块；`memberKeyword` 搜不到任何会员时**返回空页而不是全量**（否则筛选条件被静默丢弃，最容易被误读成「这些消息都发给了这个人」）。

## 验收

- 后端单测：framework 新增 `NoticeTemplatesTest` 8 例、`NoticeServiceTest` 10 例，member 新增 `AdminNoticeQueryServiceTest` 8 例；`mvn -o clean verify` 全绿、JaCoCo 门槛通过。
- 管理端 64 文件 **965 例**（新增 `utils/notices.spec.ts` 13 例）+ lint + `vue-tsc --noEmit` + `build` 四项全过；H5 27 文件 **321 例**（新增 `utils/notice.spec.ts` 7 例）+ lint + `test` + `build` 三项全过。
- **第 67 套 e2e `scripts/notice_e2e.py` 107 项全绿**：支付成功 → 首发发货 1 条 / 追加包裹不重发 → 退货退款（同意=待寄回含「7 天内寄回」、收货=已到账、金额取自 `oms_refund.amount`）→ 仅退款（无待寄回）→ 未读数与已读 / 全部已读幂等 → 查询口径（`category` 2/99、`page=0`、`size=999`、`read` 过滤）→ 跨会员隔离（乙动不了甲的消息，文案「消息不存在」）→ 游客不发信（DB 0 条、台账 `total=0`、会员接口 403）→ 管理端台账（`bizNo` 命中 2 条、手机号与昵称、`memberKeyword` 只出现该会员、不存在的手机号 `total=0`、`type`/`read` 过滤、summary 的 `days` 归一与 `readRate` 一位小数）→ 清场。并入后 `ci-e2e.sh` 共 **67 套**。
- 真机验收截图（`docs/screenshots/`）：`admin-notices.png`（台账 4 条 / 未读 3 / 已读率 25.0% / 收件会员 1 人）、`admin-notices-detail.png`（抽屉正文与「业务对象：售后单」）、`app-notices.png`（四类 pill 与卡片）、`app-mine-notices.png`（「我的」页入口角标）。

## 修掉的三处缺陷

- 管理端收件会员副标题直接渲染 `member {id}` → 改「会员 #{id}」（表格与抽屉两处）。
- 抽屉「业务对象」直接吐 `refund` / `order` 原始值 → 新增 `utils/notices.ts` 的 `bizTypeText`（order→订单、refund→售后单、空→—），并补单测。
- 8 列在 1280×960 下溢出（内容区约 990px）→ 三轮压宽：时间 118 / 分类 72 / 事件 108 / 收件 168 / 标题 min 170 / 单号 148 / 状态 84 / 读于 110 = 978。
- H5「我的」入口角标被拉成 97px 红条（`.menu-item span { flex: 1 }` 命中）→ 用更高优先级的 `.menu-item .unread-count { flex: 0 0 auto }` + `min-width: 18px` 收成小红圆；顺手把页脚硬编码的 `v0.81.0` 改成读 `package.json` 的 `APP_VERSION`，不再与发布版本脱节。

## 不做（记在案）

推送通道（App / 微信 / 短信 / 邮件）、模板管理与自定义文案、买家订阅开关、管理员收件箱、消息撤回、群发、去重表、失败重试队列、WebSocket 实时推送、多语言。

## 升级注意

- **迁移 `V68__notice.sql`**：建 `sys_notice`（`member_id / category / type / title / content / biz_type / biz_id / biz_no / read_at / created_at / tenant_id / deleted`），索引 `idx_notice_member(tenant_id, member_id, read_at, created_at)`、`idx_notice_biz(tenant_id, biz_type, biz_no)`；**不建带 `deleted` 的唯一键**（同 M30/M31/M49 的坑）。历史订单/售后**不补发消息**，从本版上线那一刻起按事件发。
- `application.yml` 新增 `yichen.mall.notice.enabled`（环境变量 `NOTICE_ENABLED`，默认 `true`）；关掉后触发点全部跳过，买家页与台账为空但接口正常。
- 权限：`PermissionRules.MODULES` 增 `notices → system`，**未新增权限点**（沿用 `system:view`）。
