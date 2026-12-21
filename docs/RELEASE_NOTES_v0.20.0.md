# 易宸商城 YiChen Mall v0.20.0

发布日期：2026-12-21 · Tag：`v0.20.0`

> 主题：**评价运营闭环** —— 评价页从「翻列表」变成「看口碑、找问题、去处理」。

## 亮点

### 1. 店铺级评价汇总

`GET /api/admin/comments/summary` 一次返回：

| 字段 | 含义 | 口径 |
|------|------|------|
| `total` / `visible` / `hidden` | 总数 / 显示中 / 已隐藏 | `total = visible + hidden` |
| `replied` / `pendingReply` | 已回复 / 待回复 | 只算显示中；待回复 = `reply` 为 `NULL` 或空串 |
| `withImage` / `last7Days` | 有图 / 近 7 天新增 | 含已隐藏 |
| `avgScore` / `positiveRate` | 均分 / 好评率 | 只算显示中，1 位小数 HALF_UP，空店铺返回 `0.0` |
| `dist.star1..star5` | 星级分布 | 只算显示中 |

所有数字现算聚合，不落冗余列，也不随下方列表筛选变化（汇总永远是店铺全量）。

### 2. 六维筛选 + 待回复口径

`GET /api/admin/comments` 改绑 `CommentQuery`：

- `status`（1 显示中 / 2 已隐藏）、`spuId`、`keyword`（评价内容 / 昵称 / 商品名）
- `score`（1~5）、`replied`（`false` = 待回复）、`withImage`
- `from` / `to`（创建日期 `yyyy-MM-dd`，含两端）

条件之间 AND，排序固定 `id DESC`；`from > to` 报「开始日期不能晚于结束日期」，`score` 越界报「评分只能是 1~5」。旧的 5 参 `adminPage` 签名保留并委托新实现。

### 3. 工作台第 6 张待办卡

`Todos` 新增 `pendingReplyComments`，位置固定在「待买家补款」与「低库存 SKU」之间，数字与评价页汇总同口径，点击直达 `/comments?replied=no`。

### 4. 买家端筛选胶囊

`GET /api/mall/spus/{spuId}/comments` 新增 `filter`：`all` / `image` / `positive`（≥4 星）/ `negative`（≤2 星），非法值回落 `all` 不报错；旧参数 `withImage=true` 仍生效且等价 `image`。H5 商品详情评价区由单个「有图」按钮升级为四颗胶囊，角标按星级分布现算（0 不显示），空态文案随筛选变化。

## 数据变更

`V21__comment_ops_index.sql` 只加索引，不动数据：

- `idx_status_created (status, created_at)`：店铺级分组与近 7 天统计、列表日期区间
- `idx_reply_status (reply(1), status)`：待回复计数与「只看待回复」

原有 `idx_spu_status` 以 `spu_id` 打头，没有 `spu_id` 条件时用不上。

## 兼容性

- 管理端列表旧调用（5 个 `@RequestParam`）与买家端 `withImage` 均保留，路径不变。
- `/api/ping` 返回 v0.20.0；Swagger 注解补齐 `@Tag` / `@Operation` / `@Parameter`。
- 前端依赖、构建命令、端口均无变化。

## 测试

| 层 | 数量 | 变化 |
|----|------|------|
| 后端单测 | 451 | 442 → 451（`CommentServiceTest` 26 → 34，看板待办断言补第 6 项） |
| 管理端 vitest | 87 | 73 → 87（`utils/commentAdmin.ts` 14 项） |
| 买家 H5 vitest | 156 | 149 → 156（`utils/commentFilter.ts` 7 项） |
| e2e | 687（12 套） | 新增 `comment_ops_e2e.py` 44 项 |

`scripts/comment_ops_e2e.py` 覆盖：权限、汇总口径重算（均分/好评率/HALF_UP）、七维筛选与组合、日期倒挂与评分越界、回复后待回复-1 / 已回复+1、隐藏后显示中-1 且均分下降、恢复复原、看板待回复同口径、买家 `filter` 四值与旧参数兼容。

## 升级指引

```bash
./scripts/dev.sh rebuild app      # 触发 Flyway V21
./scripts/dev.sh rebuild web      # 管理端新评价页
./scripts/dev.sh rebuild app-ui   # H5 筛选胶囊
```

本地若在浏览器里仍看到旧样式，强刷一次（`Cmd+Shift+R`）；`rebuild` 后 assets 哈希已变，旧页面可能命中缓存。

## 修复

`GET /api/ping` 之前把版本号写死在代码里（一直返回 `v0.18.0`），本版改为读 `build-info` 的 `BuildProperties`，发版不再需要改代码；测试同步按实际版本断言。

## 已知边界（本版不做）

追评 / 提问 / 评价奖励 / AI 情感分析 / 售后原因字典化 / 评价导出。售后原因字典刻意留到下一版：`oms_refund.reason` 是自由文本，改字典要动 200 项售后回归与两端表单，收益不匹配。
