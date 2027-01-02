# v0.91.0 · 商品咨询（买家能问、商家能答、答完发一条消息）

> 易宸商城 v0.91.0 · 2027-01-02

## 一句话

商品详情页此前只有一个静态页面：买家想问「165 的尺码偏大吗」「这个和 175 差在哪」，**没有地方问**；商家想澄清「这款没有赠品」，**没有地方答**。本版补上这一问一答——买家在详情页「问大家」提问、在自己的「我的咨询」看进度，商家在管理端台账里逐条回复；**回复落库即给提问的会员发一条站内通知**，买家不用回详情页刷新才知道有人答了。

## 为什么做

- 全仓 `grep 咨询|客服|consult` 只有文案命中：H5 `utils/refund.ts` 3 处、`AfterSaleWindow.java` 1 处「请联系客服」——**承诺了一个不存在的入口**。售后拒绝理由、规格疑问，买家只能去订单备注里写，商家看不到。
- `NoticeTypes.CATEGORY_MEMBER = 3` 的注释写着「本期未使用，给后续留位」，正好是咨询回复这类「非交易、非售后」的会员消息的落点。
- 商品评价（M8/M33）解决「买过的人怎么说」，问答解决「还没买的人想问什么」，两者不重叠：评价一条明细只能评一次，咨询可以同一人多次问（回复完再问是正常需求）。

## 怎么用

1. **买家 H5 商品详情页**「问大家」块：默认取 5 条已回复的问答，展示提问昵称（有昵称用昵称、否则手机号打码）、提问时间、问题、商家回复与回复人；底部「我要提问」输入 5~500 字，非会员点它提示先登录。
2. **买家 H5「我的」→「我的咨询」**（在「我的积分」之前）：四页签「全部 / 待回复 / 已回复 / 已关闭」，卡片带商品主图、问题摘要、状态标签与回复预览；已关闭且未回复的行提示「商家已关闭这条咨询，不会再回复」。
3. **接口**：`POST /api/consults`（`{spuId,skuId?,content}`）、`GET /api/consults/mine`、`GET /api/mall/spus/{spuId}/consults`（公开，只出已回复）、`GET /api/admin/consults`、`GET /api/admin/consults/summary`、`POST /api/admin/consults/{id}/reply`、`POST /api/admin/consults/{id}/close`。
4. **管理端**「商品咨询」页（菜单在「商品」组，复用 `comment:view` / `comment:moderate`）：五格统计条（咨询总量 / 待回复 / 回复率 / 平均回复耗时 / 已关闭）+ 四档区间 + 状态与关键词筛选 + 8 列台账；抽屉里看问题全文并回复（上限 1000 字），已关闭的单不再给回复入口。

## 触发点

| 事件码 | 分类 | 触发位置 | 发给谁 / 什么时候发 |
| --- | --- | --- | --- |
| `CONSULT_REPLIED` | 会员 | `ConsultService.reply`（条件 UPDATE 命中之后） | 回复成功的**首次**，发给提问会员；重复回复幂等不重发 |

## 实现要点

- **状态只有三个**：`0 待回复 → 1 已回复`、`0/1 → 2 已关闭`。回复与关闭都是 `eq(status, …)` 条件 UPDATE，0 行时回查现值决定「幂等返回」还是「报错」，不做 `updateById` 整行覆盖（并发会丢回复内容）。
- **回复不可修改**：内容、回复人、回复时间一次写入，管理端只提供「回复」与「关闭」两个动作，不提供编辑——买家看到的答复必须是定稿。
- **`spu_name` / `member_name` 是快照**：商品改名、会员改昵称不回刷历史问答（同 M57 `supplier_name`、M31 `origin_price` 的口径）。
- **不建带 `deleted` 的唯一键**：唯一性由 Service 校验「同会员同商品同时只允许一条待回复」，用唯一键会挡住「回复完再问」这个正常需求（同 M30/M31/M49 的坑）。
- **公开接口只出 `status=1`**：待回复和已关闭的咨询不进「问大家」，且响应体**不含 `memberId/spuId/skuId`**——前台只需要展示，不需要内部主键。
- **通知是旁路**：`ConsultService.reply` 在状态流转成功后经 `REQUIRES_NEW` 独立事务发消息，失败只 `warn` 不回滚回复；`biz_no` 派生 `C%06d`，与咨询单号同形。

## 验收

- 后端 `mvn -B -o clean verify` 全绿，单测 **2377** 例，JaCoCo 行覆盖 **86.77%** / 分支 **74.55%**（门槛 70/55）。
- 管理端 65 文件 **973 例**（新增 `utils/consults.spec.ts` 8 例）+ lint + `vue-tsc --noEmit` + `build` 四项全过；H5 28 文件 **331 例**（新增 `utils/consult.spec.ts` 10 例）+ lint + `test` + `build` 三项全过。
- **第 68 套 e2e `scripts/consult_e2e.py` 89 项全绿**：提问 6 类校验文案 → 提交与「同商品仅一条待回复」频率限制（换商品/换会员可再提）→ 我的咨询隔离与主图 → 公开问大家未回复不出、回复后出且不含内部主键 → 台账 `status/spuId/keyword/days` 四类筛选与手机号后 4 位 → summary 回复率一位小数、无已回复时平均耗时 `null` → 回复（空内容 / 不存在 id / 成功 / 幂等不重发 / 已关闭不能再回）→ 通知联动（1 条 `CONSULT_REPLIED`、`category=3`、`biz_type=consult`、收件人正确、别人读不到）→ 关闭幂等与公开消失 → 第二个会员的隔离 → 权限 4 项 → 清场回基线。并入后 `ci-e2e.sh` 共 **68 套**。
- 真机验收截图（`docs/screenshots/`）：`admin-consults.png`（4 条三态台账）、`admin-consult-reply.png`（回复抽屉）、`app-goods-consult.png`（问大家）、`app-consult-ask.png`（提问弹层）、`app-my-consults.png`（我的咨询）。

## 修掉的缺陷

- 管理端 8 列总宽 1140 > 内容区 992，`fixed="right"` 把「回复时间」遮住 → 三轮压宽到 **122 / 150 / 132 / 160 / 86 / 84 / 112 / 126 = 972**，8 列全可见。
- H5「我的咨询」里已关闭且未回复的行原显示「商家还没回复，回了会在消息里通知你」（语义相反，会让买家等一条永远不来的消息）→ `utils/consult.ts` 新增 `noReplyHint(status)`，`closed → 商家已关闭这条咨询，不会再回复`。
- H5「问大家」回复块被时间挤成三行 → 重排为「昵称 + 时间」一行、「问：…」整行、回复块内「商家回复」小标题 + 内容整行（CSS 由 flex 改块级）。

## 不做（记在案）

多轮对话（买家追问）、优先级分派与 SLA、图片/视频附件、机器人自动答、站外推送（App / 短信 / 微信）、匿名展示、跨店问答聚合、咨询内容审核流。

## 升级注意

- **迁移 `V69__consult.sql`**：建 `pms_consult`（`consult_no / spu_id / spu_name / sku_id / member_id / member_name / sku_name / content / status / reply_content / reply_by / reply_time / closed_time / created_at / tenant_id / deleted`），索引 `idx_consult_spu(tenant_id, spu_id, status, created_at)`、`idx_consult_member(tenant_id, member_id, created_at)`、`idx_consult_status(tenant_id, status, created_at)`；**不建带 `deleted` 的唯一键**。历史订单**不回溯**生成咨询，从本版上线起按新提问落库。
- 通知事件码新增 `CONSULT_REPLIED`：`NoticeTypes.ALL` 由 5 码变 6 码（`categoryOf` 归「会员」），如果外部系统按 `ALL` 长度做校验需要同步。
