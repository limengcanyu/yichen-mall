# 易宸商城 YiChen Mall v0.54.0 · 供应商主数据与补货拆单

## 一句话

上一版的补货单能算出「补多少」，但答不了「向谁买」。本版补上供应商主数据：一家供应商一行，SKU 挂一个主供应商，生成补货单时按供应商自动拆成多张单——采购拿到手的就是能直接发出去的分单。

## 为什么需要它

M55 算出建议量、M56 记了到货，链条里还差最前面那一步：

- **不知道向谁买**。补货单上没有供应商，采购得自己对着 Excel 猜，一张单要发给三家供应商。
- **一单混多家**。勾了 10 个 SKU 生成一张单，其中 3 个属于 A 家、7 个属于 B 家，实际只能拆开发，系统里却是一张单，「已下单」到底下给谁说不清。
- **供应商停用了别人不知道**，还在照旧下单。

同时要守住上一版的语义：**补货单仍是意向单，全程不动库存**；拆单只是把一张意向单拆成 N 张，不改变状态机与到货链路。

## 做了什么

1. **`V38__supplier.sql`** ——
   - 新表 `pms_supplier`：`code`（可空，建后不可改）/ `name` / `contact` / `phone` / `address` / `status`（1 启用 0 停用，**只启停不删除**）/ `remark` / `tenant_id` / 时间戳 / `deleted`，索引 `idx_supplier_code`、`idx_supplier_name`、`idx_supplier_status`。**不建带 `deleted` 的唯一键**，编码与名称唯一性由服务层现查。
   - `pms_sku` 加 `supplier_id`（可空）+ `idx_sku_supplier`；`pms_replenish_order` 加 `supplier_id` / `supplier_name`（快照）+ `idx_replenish_order_supplier`。
   - 种子 3 家（幂等 `INSERT ... SELECT ... FROM DUAL WHERE NOT EXISTS`）：`SUP0001 华东数码供应链`、`SUP0002 深圳优选电子`、`SUP0003 云栖自营仓`；`demo_data.sql` 把 1000~1005 / 1006~1011 / 1012~1020 分别挂到这三家，**1021~1024 故意留空**，用来演示「未指定供应商」那一组。

2. **供应商编码规则（`SupplierNoService`，唯一实现）** —— 留空按 id 生成 `SUP{id:04d}`（先插后回写，0 行回查兜底）；手填需 `^[A-Z0-9][A-Z0-9_-]{1,31}$`、统一转大写、**不得占用 `SUP+数字` 自动号段**（`SUP001` 也算，不留「看着像自动码实为手填」的口子）；**创建后不可改码**（编辑接口压根没有 `code` 字段）。

3. **4 个管理端端点**：`GET /api/admin/suppliers`（`keyword` 同时匹配编码 / 名称 / 联系人 + `status` + 分页，每行带 `skuCount`）、`POST`、`PUT /{id}`（无 code）、`PUT /{id}/status`（只启停）。

4. **SKU 挂主供应商走商品编辑**：`SpuCreateRequest/SpuUpdateRequest` 的 `skus[].supplierId` 是三态——**缺省 = 不动、`0` = 清空、正数 = 设置**；清空必须走 `LambdaUpdateWrapper.set()`（`updateById` 会跳过 null，清不掉）；不存在的 id 报「供应商不存在，请刷新后重试」并整单回滚。

5. **生成补货单按供应商自动拆单（`ReplenishService`）** —— 分组顺序 `supplier_id ASC`、未指定排最后，`LinkedHashMap` 逐组插单头 + 明细；单张时顶层回填 `orderId / replenishNo`（兼容旧调用方），多张时这两个字段为 null 并给 `splitHint`：`按供应商拆成 N 张补货单（其中 1 张未指定供应商）`。`created` 仍等于明细总行数（M55 语义不变），新增 `orderCount` 与 `orders[]`（每张带 `orderId / replenishNo / supplierId / supplierName / itemCount / totalQty`）。

6. **管理端**：新增「供应商」主数据页（图例启停计数、状态筛选、关键词、行内启停 + 二次确认、抽屉表单、跳商品页）；商品抽屉 SKU 表加「主供应商」下拉（选中只回填名称，避免把列挤爆）与详情列；补货页预览表加「供应商」列（停用时橙色标注）、补货单列表与详情加供应商、确认框动态提示「将按供应商拆成 N 张补货单」。

## 口径与防错

| 场景 | 行为 |
| --- | --- |
| 一 SKU 多个供应商 / 报价比价 | 不支持，`pms_sku.supplier_id` 只有一个主供应商 |
| 「同 SKU 只允许一张待下单」 | 仍按 **SKU** 判定，不按供应商；拆单不影响这条去重 |
| 供应商停用 | 不阻断补货（预览给 `supplierInactive` 提示、单头仍按名字快照），补货照常生成、到货照常登记 |
| 全部 SKU 都未指定供应商 | 合成 1 张单，`supplier_id` / `supplier_name` 为 null |
| 编辑商品时没传某个 SKU 的 `supplierId` | 不动该 SKU 的供应商（**没填 ≠ 清空**） |
| 想清空某个 SKU 的供应商 | 传 `0` |
| 供应商编码撞号 / 重名 | 报「供应商编码已存在：X」/「供应商名称已存在：X」，整单不落库 |
| 删除供应商 | 不提供，只能停用（历史补货单里有名字快照，删了会断链） |

## 试一下

```bash
./scripts/dev.sh start && ./scripts/dev.sh demo && ./scripts/demo-seed.sh
# 管理端 http://localhost:8082
# 1) 商品管理 → 编辑任一商品 → SKU 行选「主供应商」（下拉显示 编码 + 名称）
# 2) 库存流水 → 补货建议 → 勾几个分属不同供应商的 SKU → 生成
#    → 提示「将按供应商拆成 N 张补货单（A、B、未指定供应商）」
# 3) 补货单列表按供应商分开，各自「标记已下单」→「登记到货」，各单独立入库
```

## 数字

- 后端 **1315** 单测，行覆盖 **85.55%** / 分支 **72.65%**
- 管理端 **415** 单测（34 文件），H5 **291** 单测
- e2e **33 套 2210 项**（新增第 33 套 `scripts/supplier_e2e.py` 89 项）
- schema **V38**

## 已知边界（本版不做）

采购单 PO / 采购价 / 应付、一 SKU 多供应商与报价比价、供货比例与拆量、到货质检（顺延为下一版候选）、CSV 批量导入导出加供应商列（M44-2 11 列与 M44-3 3 列保持原样）、供应商结算与对账。
