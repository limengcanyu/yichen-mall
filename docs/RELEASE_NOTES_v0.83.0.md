# v0.83.0 · 售后超时自动关闭（买家不寄回，名额与额度不再被永久占住）

> 易宸商城 v0.83.0 ｜ 2027-01-01 ｜ M86

## 一句话

「待买家退货」有了时限：商家同意后 7 天仍未收到寄回，系统把这张售后单转成**已超时关闭**，把占着的售后名额与退款额度都放出来；这次不退款、不动库存、不退券、不返积分——它只是把「卡住的位置」解开。

## 这个版本解决什么

M12 之后，售后单走到「4 待买家退货」就没有任何时限了。买家一直不寄回，商家手上只有一个「拒绝」按钮，但拒绝的语义是「我不同意这次售后」——和「我同意了、货却没回来」完全是两件事，混在同一个理由字段里，事后看单分不清。

更硬的后果在数据上：

- `RefundService.create` 有两条硬拦——**同一订单同时只允许一张进行中的售后单**（状态 0/4/5/6/8）、**`oms_order.refunded_amount` 额度占用**。两者都只有「拒绝」或「撤销」才释放。
- 一张停住的「待退货」单，等于把这件商品的售后名额和额度一并锁死，买家想重新申请也提不出来。
- 整单售后还会让订单永久停在「退款中(5)」——商家连「重新发货」都做不了。

## 关键口径（只有一处实现）

| 项 | 口径 |
| --- | --- |
| 扫描范围 | 只认 `status = 4`（待买家退货）。5 待商家收货、8 待买家补款一律不扫 |
| 起算锚点 | `audit_time`（商家同意那一刻），历史数据兜底 `updated_at` |
| 到期日 | `锚点日期 + N 天`，`N` 由 `yichen.mall.after-sale.return-timeout-days` 控制，默认 **7** |
| 是否超期 | **到期日当天仍可操作**，只有 `overdueDays >= 1` 才关 |
| 开关 | `<= 0` 关闭整个功能（预览 `scanned = 0`） |
| 关闭动作 | 状态 → **9 已超时关闭**，写 `close_reason` / `close_time` / `operator = system:timeout`，**释放额度**并让「退款中」订单退回申请前状态 |
| 不做的事 | 不退款、不退券、不返积分、**不动库存、不写库存流水** |
| 文案 | 「超过 {N} 天未寄回商品，系统自动关闭」 |

口径只落在 `support/ReturnTimeoutWindow` 一个类里；`AfterSaleCloseService` 只做编排，`RefundService.closeTimeout` 是唯一写状态的地方。

## 接口

```
POST /api/admin/refunds/auto-close?dryRun=true   # 默认只读
```

返回：

```json
{
  "dryRun": true,
  "timeoutDays": 7,
  "scanned": 1,
  "closeable": 1,
  "closed": 0,
  "items": [
    {"id": 25, "refundNo": "RF...", "orderNo": "Y...", "type": 2, "typeLabel": "退货退款",
     "status": 4, "statusLabel": "待买家退货", "quantityTotal": 1, "amount": 39.0,
     "anchor": "2026-12-23T11:27:43", "deadline": "2026-12-30", "overdueDays": 2,
     "reason": "超过 7 天未寄回商品，系统自动关闭"}
  ]
}
```

`dryRun=false` 时每行再加 `result`：`SUCCESS` / `SKIPPED`（预检时状态已经不是 4）/ `FAILED`（进事务后失败）。逐单独立事务，**允许部分成功**——因为每张售后单是独立业务，不是一批必须同生共死的行。

定时任务 `ReturnTimeoutTask` 每 60s 逐启用租户跑同一条路径（`yichen.mall.after-sale.check-interval-ms`，默认 60000）。

## 管理端

- 售后页 KPI 加第 9 卡「已超时关闭」，页签加「超时关闭」
- 页头「超时清理」→ 680px 抽屉：顶部三格「阈值 / 扫到待退货 / 可关闭」，表格四列（售后单 + 类型·件数 / 订单号 + 进 4 于 / 到期 / 滞期），执行后追加「结果」列，页脚「关闭 N 单」并写明「不退款、不动库存」
- 售后详情在拒绝理由后补关闭时间与橙色关闭原因 + 「额度已释放，未退款、未动库存」

## H5

状态 9「已超时关闭」灰点显示，时间线停在「商家审核」之后；售后卡新增关闭原因块（含「如你已寄出商品，请联系商家处理」），不再显示「撤销」，但底部「申请售后」仍在——名额已释放，可以重新申请。

## 顺手修掉的一个真实缺陷

`RefundMapper.selectInProgressByOrderId` 的 SQL 白名单写的是 `status IN (0, 4, 5, 6)`，而 Java 侧 `RefundStatus.inProgress()` 含 `WAIT_DIFF_PAY(8)`。也就是说换货单停在「待买家补款」时，同一订单还能再提一张售后——正是那条硬拦本该挡住的口子。已改为 `IN (0, 4, 5, 6, 8)` 并补了契约单测，防两处口径再漂。

## 验收

- 后端 **2133** 例单测（trade 531 → 550；全量 `mvn -o clean verify` 实测，JaCoCo 逐模块门槛全过）：`ReturnTimeoutWindowTest` 8 例、`AfterSaleCloseServiceTest` 6 例、`RefundMapperContractTest` 1 例、`RefundServiceTest` +4 例
- 新增第 60 套 `scripts/after_sale_timeout_e2e.py` **52 项**全绿（自建 5 张已发货订单 + 4 张对照单，逐项验证预览只读、边界日、5/8 不扫、关闭副作用、再申请、幂等、权限、清场回基线）
- 售后四套回归：`refund_e2e` 40/40、`refund_v2_e2e` 200/200、`refund_reason_e2e` 52/52、`refund_batch_e2e` 63/63
- 管理端 **888** 例 / 58 文件、H5 **306** 例 / 25 文件，lint + 类型检查 + build 全通过
- 真机验收：抽屉预览 / 执行结果 / 售后详情 / 「超时关闭」页签 / H5 售后卡，另有一次**定时任务真实生效**的观测——`audit_time` 前移后仅等一分钟，`ReturnTimeoutTask` 就自动把单关成 9
- schema 到 **V62**；e2e 共 **60 套**

## 边界（本版不做）

- **8 待买家补款不自动关**：它与「待退货」不同，牵动的是悬置的补款单（`oms_refund_pay`），关掉会让支付单与售后单状态错位，需单独设计
- 自动关闭不重发通知、不回补任何实物
- 不做「关闭后可申请次数上限」、不做超时天数按商家可配（只走全局配置）
