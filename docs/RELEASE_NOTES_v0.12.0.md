# 易宸商城 YiChen Mall v0.12.0

> 订单发货物流：商家发货必须登记承运商与运单号，买家在订单详情直接看到并复制单号。

## 亮点

- **发货不再是「点一下」**：`PUT /api/admin/orders/{id}/ship` 从空 body 改为 `{company, trackingNo}` 必填；承运商 1–32 字、运单号 4–64 位（去空白、转大写、仅字母数字与短横线）。历史「无物流发货」从此不可能再发生。
- **一条 UPDATE 落地**：状态 `1 → 2`、`ship_time`、`ship_company`、`ship_no` 仍走 `OrderMapper.shipOrder` 同一条条件 UPDATE，并发下不会出现「已发货但没有单号」的中间态；0 行命中统一提示「订单状态已变更，请刷新后重试」。
- **数据**：`V15` 给 `oms_order` 加 `ship_company VARCHAR(32)`、`ship_no VARCHAR(64)`，可空、历史不回填、不加索引（列表不做物流维度筛选）；换货补发原有的 `reship_company/reship_tracking_no` 保持不变，两条链路互不影响。
- **买家 H5**：订单详情在自动确认提示下方新增「物流信息」卡（浅靛渐变），展示承运商、等宽单号、发货时间与胶囊「复制」；复制优先 `navigator.clipboard`，退回隐藏 textarea + `execCommand`，都失败提示「请长按单号手动复制」；只有 `status ≥ 2` 且排除退款中/已退款/已取消、公司与单号都有值才渲染，历史单不出现空卡。
- **管理端**：列表「发货时间」列升级为「发货信息」（承运商 + 等宽单号 + 灰色时间，无单号回退时间或「—」）；详情抽屉补「承运商」「运单号」两行；发货从按钮直发改为弹层——订单号提示、`el-select filterable allow-create` 选承运商（9 家常客快递，可自由输入）、运单号输入、提交 loading，成功后 toast「已发货，买家可在订单详情查看物流」。

## 接口

- `PUT /api/admin/orders/{id}/ship`，body `{"company": "顺丰速运", "trackingNo": "SF1234567890"}`（body 省略或空对象返回「请填写快递公司」，不再是「系统繁忙」）
- `GET /api/orders/{id}`、`GET /api/admin/orders/{id}` 及两端列表新增 `shipCompany`、`shipNo`

## 验证

- 后端 354 项单测（`OrderServiceTest` 新增 4 项：单号规范化、空公司/短单号/非法字符、并发 0 行、详情返回物流）、Checkstyle 0；H5 78 项、管理端 43 项前端单测。
- 6 套 e2e 共 357 项断言全绿（`refund_v2_e2e.py` 新增 L 段 12 项，167 → 179）。
- 真实库冒烟：`" sf1234567890 "` 落库 `SF1234567890`、重复发货被状态机拒、空 body / 短单号 / 非法字符分别给出预期提示、买卖双方详情都能读到物流。

## 兼容性

- 老库 Flyway 自动迁移到 V15，无需手工改表；两列可空，历史订单物流区不展示。
- **一处破坏性变更**：发货接口 body 由可选变必填，仓库内 19 处脚本与两个 UI 已同步；外部直接调用方需补 body（项目未对外承诺 API 稳定）。
- 不做物流轨迹查询（需第三方快递 API key）、不做拆包裹与发货后改物流。
- 版本接口 `/api/ping` 返回 `pong @ yichen-mall v0.12.0`。
