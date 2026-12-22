# 易宸商城 v0.31.0 发布说明

> 发布日期：2026-12-22 ｜ schema：V29 → **V30** ｜ 后端 **830** 单测 ｜ 管理端 **214** / H5 **268** ｜ e2e **21 套 1243 项**

本次是 M38「退货物流跟踪」的完整落地：买家寄回商品后能看到真实的时间线，商家在后台能一眼看到「买家到哪一步了」。发货轨迹在 M25 已经做完，这次把**退货方向**补齐，售后闭环从「填个单号就等着」变成「看得见的物流」。

## 一、做了什么

### 1. 退货也有时间线了（买家 H5）

售后卡「退货物流」一行后面多了「查看退货物流 ›」，点开是从底部升起的弹层：承运商 + 单号（可复制）+ 状态胶囊 + 节点时间线 + 一句进度提示。

文案是**退货专用**的一套，不能套用发货的：

| 渠道状态码 | 发货轨迹（M25） | 退货轨迹（M38） |
|---|---|---|
| `PICKED` | 已揽收 | **买家已寄出** |
| `TRANSIT` | 运输中 | 运输中 |
| `DELIVERING` | 派送中 | 派送中 |
| `SIGNED` | 已签收 | **商家已签收** |

同一个 `PICKED`，在发货语境里是商家交给快递，在退货语境里是买家交给快递——主语不同，混用会让买家以为商家已经收到货。

### 2. 商家后台能查、能刷（管理端）

售后列表操作区加「退货轨迹」（仅退货退款/换货出现，买家还没填单号时置灰并给出 tooltip），详情抽屉的「退货物流」也带入口；弹层右上角「刷新轨迹」会强制拉一次渠道，成功后提示「已刷新，新增 N 条节点」。

### 3. 同步策略与发货轨迹同一套口径

| 维度 | 口径 |
|---|---|
| 懒同步 | 读接口时顺带同步，不需要定时任务 |
| 节流 | `yichen.mall.logistics.refresh-minutes`（默认 10 分钟），`<=0` 关闭节流 |
| 幂等 | `INSERT IGNORE`，唯一键 `(refund_id, node_time, status_code)` |
| 渠道异常 | 只 warn，沿用已缓存节点，不写 `synced_at`（下次还会重试） |
| 渠道返回空 | `added=0`，不写 `synced_at` |
| **终态** | **商家确认收货（`receive_time` 非空）**，之后不再拉渠道 |

终态为什么不用 `SIGNED` 节点？因为 `MockLogisticsChannel` 的签收节点是按寄出时间算出来的——如果用它判终态，演示数据会在「算出签收」的那一刻永久冻结，反而看不到「商家收货才结束」的真实语义。真正决定退货结束的是商家点的那一下「确认收货」。

## 二、数据与接口

### 新增表 `oms_return_trace`

```sql
CREATE TABLE oms_return_trace (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL DEFAULT 0,
  refund_id BIGINT NOT NULL,
  refund_no VARCHAR(64) NOT NULL,
  node_time DATETIME NOT NULL,
  status_code VARCHAR(16) NOT NULL,
  description VARCHAR(128) NOT NULL,
  location VARCHAR(64) DEFAULT NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  deleted TINYINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_return_trace_node (refund_id, node_time, status_code),
  KEY idx_return_trace_refund (refund_id, node_time)
);
ALTER TABLE oms_refund ADD COLUMN return_trace_synced_at DATETIME NULL;
```

**为什么不复用 `oms_ship_trace`**：那张表的唯一键和查询维度都绑 `package_id`（一单多包裹），退货是「一售后单一条退货物流」。硬塞 `refund_id` 会把两套语义搅在一张表里，后面再做「退货多包裹」时更绕。物理隔离、口径共用，是代价最小的选择。

### 3 个接口

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/api/refunds/{id}/return-traces` | MEMBER（本人） | 买家查自己售后单的退货轨迹，非本人返回「售后单不存在」 |
| GET | `/api/admin/refunds/{id}/return-traces` | ADMIN | 后台查看 |
| POST | `/api/admin/refunds/{id}/return-traces/sync` | ADMIN | 强制刷新，返回 `added` |

响应字段：`refundId / refundNo / refundType / company / trackingNo / returnTime / receiveTime / received / trackable / syncedAt / statusCode / statusText / nodes[] / added`。

`trackable=false` 时 `statusText` 会给一句人话兜底：仅退款单「仅退款无需寄回」、没填单号「尚未填写退货单号」、填了单号但没寄出时间「等待买家寄出」、寄出了但渠道还没出节点「已寄出，等待揽收」。

## 三、验证

| 项 | 结果 |
|---|---|
| 后端单测 | 818 → **830**（`ReturnTraceServiceTest` 12 用例，覆盖越权、仅退款、无单号、无寄出时间、懒同步落库、节流内跳过、节流关闭、收货终态、渠道空结果、渠道异常兜底、退货文案全量） |
| 覆盖率 | trade 模块行 81.1% → **81.5%**、分支 65.9% → **66.7%**；整体行 86.6% → **86.7%**、分支 70.7% → **71.1%**，九模块 JaCoCo 门槛全过 |
| 管理端 | lint 0 问题、**214** 单测、`vue-tsc --noEmit` build 通过 |
| H5 | lint 0 问题、256 → **268** 单测（`returnTrace.spec.ts` 12 用例）、build 通过 |
| e2e | 新增第 21 套 `scripts/return_trace_e2e.py` **45 项**，二十套 → **二十一套 1243 项** |
| OpenAPI | 143 → **146** 端点，`summary` 覆盖率仍 **100%** |
| Flyway | `V30 / return logistics / success=1`，空库与既有库均通过 |

e2e 里有两处刻意的写法值得记下来：

- **时间不 sleep**：用 `UPDATE oms_refund SET return_time = NOW() - INTERVAL 31 HOUR` 直接前移寄出时间并清掉已落节点，断言节点数从 1 → 4 → 5、文案从「买家已寄出」→「派送中」→「商家已签收」。
- **退货退款/换货必须先发货**：`未发货订单只能申请仅退款`，脚本先调管理端发货接口再申请售后，否则整条链路起不来。
- **时间上界对齐服务端时钟**：断言「节点不晚于当前时间」不能拿脚本本地 `now` 比——app 容器固定 `TZ=Asia/Shanghai`，而 GitHub runner 是 UTC，节点会「超前 8 小时」。改为用本次响应里的 `syncedAt`（服务端同步时刻）作上界。

> 发版前修的第二个问题：`sync` 写完 `return_trace_synced_at` 后没回写内存对象，导致首次同步的响应 `syncedAt` 仍为 `null`（管理端「上次更新」空白）。现在同步成功即回写，响应里的 `syncedAt` 就是这次同步的时刻。

## 四、升级说明

```bash
git pull
./scripts/dev.sh rebuild app     # 跑 Flyway V30（新增表 + 一列）
./scripts/dev.sh rebuild web     # 管理端售后页新按钮
./scripts/dev.sh rebuild app-ui  # H5 售后卡新入口
```

无破坏性变更：老售后单 `return_trace_synced_at` 为 NULL、`oms_return_trace` 无行，接口返回 `trackable` 按现有单号/寄出时间现算，历史数据不需要回填。仅退款单、未填单号的退货单查询会拿到明确的兜底文案而不是空数组。

## 五、已知限制（明确不做）

- **接入真实快递网络**：现在是 `MockLogisticsChannel`（按寄出时间 +0/6/18/30/36h 生成 5 个节点）。接快递 100 / 快递鸟需要商户资质与付费套餐，暂不排期。
- **退货多包裹**：一次退货只对应一个退货单号，拆分寄回不支持。
- **退货运费承担 / 上门取件 / 退货地址簿**：仍留 v2。
- **轨迹推送**：没有主动通知，靠读接口懒同步。
- **签收节点自动触发商家收货**：明确不做——商家必须自己验货点「确认收货」，避免「快递显示签收但其实少件」的纠纷。
- **发货 + 退货双时间线合并展示**：两个弹层各自独立，不画一张大图。

## 六、下一步

售后域的核心闭环到这里基本齐了：整单/单品退款、退货物流、换货（含换规格、退差价、补收差价）、售后期限、自动确认收货、退货轨迹。接下来可选方向：

1. **真实支付渠道**（微信/支付宝）—— 需要商户资质与密钥，等账号到位再立项；
2. **demo 云部署** —— 需要一台云服务器或托管平台账号；
3. **营销域**（优惠券之外的分销、拼团、秒杀深化）—— 需求面更大，适合等前两项落地后再说。
