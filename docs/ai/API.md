# API.md — 已实现接口清单

> 基础地址：`http://localhost:8081`。除标注"公开"外均需 `Authorization: Bearer <token>`。
> **OpenAPI 注解约定**：新增/修改接口要带 `@Tag` + `@Operation`（`summary` 一句话、`description` 写口径与副作用），参数用 `@Parameter`，DTO 关键字段用 `@Schema`；在线文档 `http://localhost:8081/swagger-ui.html`，原始描述 `http://localhost:8081/v3/api-docs`。参考实现：`StockLogController`、`SkuController`、`SkuStockRequest`。
> 响应统一结构：`{"code":0,"msg":"成功","data":...}`；分页 data 为 `{"total":N,"records":[...]}`。
> 分页参数统一归一化（`common/api/PageQuery`）：`pageNo < 1` 按第 1 页处理，`pageSize` 非正数取各接口默认值，**上限 100**（超出按 100 返回）；下单 `skuIds` 最多 100 个、新建商品 `skus` 最多 50 条，超出返回参数校验错误。

> **交互式文档**：后端启动后打开 `http://localhost:8081/swagger-ui.html`（Swagger UI），
> 或在 `/v3/api-docs` 获取 OpenAPI 3 JSON（生产设 `SWAGGER_ENABLED=false` 关闭）。Actuator 在独立管理端口 8091，业务端口不响应 `/actuator/**`。接口按 `admin`（管理端）/`mall`（买家端）分组；
> 调试鉴权接口时点右上角 **Authorize** 填入登录返回的 token（无需 `Bearer ` 前缀）。
> 本文档是接口速查表，Swagger UI 由 springdoc 运行时从 Controller 自动生成，两者内容一致。

## 认证

| 方法 | 路径 | 鉴权 | 说明 |
|------|------|------|------|
| GET | /api/ping | 公开 | 探活 |
| POST | /api/auth/login | 公开 | 登录，返回 accessToken 与有效期（分钟） |
| GET | /api/auth/me | ADMIN | 当前用户 userId/username |
| PUT | /api/auth/password | ADMIN | 修改密码 `{oldPassword, newPassword}`，新密码 8-32 位、不能与原密码相同；`/api/auth/**`（登录除外）仅 ADMIN |

```bash
# 登录示例（初始账号 admin / yichen123，仅本地开发）
curl -X POST http://localhost:8081/api/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"yichen123"}'
# 后续请求带: -H "Authorization: Bearer <accessToken>"
```

## 商品分类（/api/admin/categories）

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | / | 创建分类 `{name, parentId(默认0=顶级), sort(默认0)}` → 返回新 id |
| PUT | / | 更新分类 `{id, name, sort?, status?}` |
| DELETE | /{id} | 逻辑删除；有子分类或分类下仍有商品时返回业务错误（提示先删子分类 / 先移走商品） |
| GET | /tree | 全量分类树（children 嵌套，按 sort 升序） |

## 商品 SPU/SKU（/api/admin/spus）

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | / | 创建商品（SPU+SKU 同事务）：`{spuNo?, name, categoryId, subTitle?, mainImage?, skus:[{skuNo?, name, price, stock}]}`，新建商品默认下架(status=0)；`spuNo`/`skuNo` 留空则按 id 自动生成（`SP000100` / `SP000100-0001`），手填需通过格式与唯一性校验且不得占用 `SP+数字` 自动号段，保存后统一转大写、创建后不可修改；`skuNo` 非空时必须为 `{spuNo}-` 前缀 |
| GET | /?pageNo=&pageSize=&categoryId=&name=&spuNo= | 分页查询，name 模糊匹配，`spuNo` 精确匹配（trim + 转大写）；列表项含 `spuNo` |
| GET | /{id} | 详情，含 `spuNo`、`images`/`detailImages`（M49，按 `sort_no` 升序，无图返回空数组）与 skus 列表（每个 SKU 带 `skuNo`、`stock`、`lockedStock`、`status`） |
| PUT | /{id} | 编辑商品（SPU 字段 + SKU diff）：`{name, categoryId, subTitle?, mainImage?, skus:[{id?, skuNo?, name, price, stock?, status?}]}`。带 id 为更新、无 id 为新增、缺失为删除；已有 SKU 的 `stock` 被忽略（走调库存接口），`skuNo` 也只对新增行生效；有订单引用的 SKU 不能删除，只能 `status=0` 停用 |
| PUT | /{id}/status | 上/下架 `{status: 0|1}` |
| — | 图片字段（M49） | `POST /` 与 `PUT /{id}` 都支持可选 `images`（商品相册，≤9）与 `detailImages`（图文详情，≤20）：**整组覆盖**——不传或 `null` 不动、`[]` 清空、传数组整组替换；地址需以 `http://`/`https://`/`/` 开头、单条 ≤512、组内不得重复；校验失败整单不落库 |
| GET | /export?spuNo=&keyword=&categoryId=&status= | 导出 CSV（M44）：一行一个规格、商品级字段只在首行，带 UTF-8 BOM；筛选参数与列表同口径（`spuNo` 精确 / `keyword` 名称或副标题 / `categoryId` / `status`）；`Content-Disposition` 文件名为 `spus-yyyyMMdd-HHmm.csv`，无 SKU 的商品也输出一行（规格列留空）。**不走 `R<T>`**，直接返回 `text/csv` |
| GET | /import-template | 下载导入模板（M44）：表头 + 2 行「新建商品」示例，同样带 BOM、直接返回 `text/csv` |
| POST | /import/preview | 预览导入（M44）：multipart `file`，只解析与校验、**不落库**；返回 `{total, valid, invalid, willCreateSpus, willUpdateSpus, willCreateSkus, willUpdateSkus, errors[], warnings[]}`，`errors/warnings` 每项 `{line(1 基，表头是第 1 行), field, message}`。单文件 ≤2MB、≤500 数据行、表头必须含 `spuName/skuName/price`（否则业务错误）；`spuNo` 留空即新建、同一文件内重复 `spuNo`（非续行）报错；新建商品禁填 `skuNo`、单商品规格 ≤50；已有规格的 `stock` 只 warning 并按「库存列已忽略」处理；组内有错则整组不计入「将新建/更新」 |
| POST | /import | 执行导入（M44）：multipart `file`，**任一错误整批回滚**并以业务错误返回第一处问题；返回 `{createdSpus, updatedSpus, createdSkus, updatedSkus, skippedStockCells}`。新建走自动编码，更新只改填了的字段（没填 ≠ 清空），不动已有 SKU 库存 |

## SKU 库存与价格（/api/admin/skus）

| 方法 | 路径 | 说明 |
|------|------|------|
| PUT | /{id}/stock | 调整可用库存：`{mode: "SET"\|"DELTA", value}`。SET 覆盖为绝对值（≥0），DELTA 为增减量（结果不得为负）；只动 `stock`，不动 `locked_stock`；返回 `{id, stock, lockedStock}`。每次调整写一条 ADJUST 库存流水 |
| GET | /export?spuId=&keyword= | 导出当前库存（M44-3）：列固定 `skuNo,spuNo,spuName,skuName,price,stock,lockedStock,status`，`spuId` 精确 / `keyword` 匹配规格编码或规格名，带 UTF-8 BOM、文件名 `skus-yyyyMMdd-HHmm.csv`。**不走 `R<T>`**，直接返回 `text/csv` |
| GET | /stock/import-template | 下载库存导入模板（M44-3）：表头 `skuNo,mode,value` + 2 行示例，带 BOM、直接返回 `text/csv` |
| POST | /stock/import/preview | 预览库存调整（M44-3）：multipart `file`，只校验不落库；返回 `{total, valid, invalid, rows[]}`，每行 `{line, skuNo, spuNo, skuName, mode, value, stockBefore, stockAfter, valid, message}`。单文件 ≤2MB、≤500 行、表头必须含 `skuNo/mode/value`；`mode` 只能是 `SET`（覆盖，≥0）/`DELTA`（增减，结果不得为负），`value` 必须是整数；同一文件内 `skuNo` 重复报错；无效行 `stockAfter` 置空 |
| POST | /stock/import | 执行库存调整（M44-3）：multipart `file`，任一行不可执行则整批拒绝并指出第一处问题；逐行调用 `SkuStockService.adjust`（同一事务，每行写一条盘点流水），返回 `{adjusted, netChange}` |
| PUT | /{id}/price | 单条改价（M50）：`{price}`，覆盖语义，`>0`、最多两位小数、`≤99999999.99`；返回 `{id, skuNo, skuName, priceBefore, priceAfter}`。不写价格流水，只 `log.info` 一条；不改订单快照，购物车/列表即时取新价 |
| GET | /price/import-template | 下载改价模板（M50）：表头 `skuNo,price` + 2 行示例，带 BOM、文件名 `sku-price-import-template.csv`，直接返回 `text/csv`（**不走 `R<T>`**） |
| POST | /price/import/preview | 预览改价（M50）：multipart `file`，只校验不落库；返回 `{total, valid, invalid, rows[]}`，每行 `{line, skuNo, spuNo, skuName, priceBefore, priceAfter, valid, message}`。单文件 ≤2MB、≤500 行、表头必须含 `skuNo,price`（多余列忽略，可直接用 `/export` 的文件只改 `price` 列回传）；同一文件内 `skuNo` 重复该行报错；**价格超两位小数直接拒绝、不四舍五入**；`priceAfter == priceBefore` 视为有效（重复执行天然幂等） |
| POST | /price/import | 执行改价（M50）：multipart `file`，任一行不可执行则整批拒绝并指出第一处问题；逐行调用 `SkuPriceService.change`（同一事务），返回 `{adjusted, raised, lowered, unchanged}` |
| GET | /api/admin/banners | 运营位列表（含下架），按 `sort`、`id` 升序，额外返回 `status`、`updatedAt` |
| POST | /api/admin/banners | 新增运营位：`{title, subtitle?, imageUrl?, linkType?, linkTarget?, sort?, status?}`；`title` 必填，`linkType=PRODUCT/CATEGORY` 时 `linkTarget` 必填，`NONE` 时忽略目标；返回主键 |
| PUT | /api/admin/banners/{id} | 编辑运营位（全量覆盖可变字段）；不存在返回「运营位不存在」 |
| DELETE | /api/admin/banners/{id} | 逻辑删除，买家端立即不可见 |
| GET | /api/admin/stock-logs | 库存流水分页：`skuId`、`orderNo`、`changeType` 可选筛选（可组合），`pageNo`/`pageSize`（默认 20，上限 100），按 `id` 倒序。每项含 `changeType`（1 锁定/2 支付扣减/3 取消回补/4 盘点调整）、`changeQty`、`lockedQty`、`stockAfter`、`lockedStockAfter`、`orderNo`、`operator`、`remark` |

## 文件上传（/api/admin/files，仅 ADMIN）

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | /upload | multipart：`file` + `subDir`（仅 `goods` / `category` / `banner`）。返回 `{url, originalName, size}`，`url` 可直接写回 `mainImage`。限 PNG/JPG/GIF/WebP、≤5MB，带魔数校验；每用户每小时 60 次上传上限；**不再接受 SVG**（避免同源脚本执行）。静态资源经 `/uploads/**` 映射 |

## 买家前台 · 公开接口（/api/mall，免登录）

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | /api/mall/guest | 换取游客令牌 `{clientId?}` → `{token, clientId, userId, username, expireMinutes}`；首次不传 clientId，服务端签发带 HMAC 签名的 `clientId`，之后原样回传即稳定映射同一负数 userId；明文/被篡改则视为新游客 |
| GET | /api/mall/banners | 首页运营位（仅 status=1，按 `sort`、`id` 升序）；每项含 `title`、`subtitle`、`imageUrl`（可空，空则前台用渐变底）、`linkType`（NONE/PRODUCT/CATEGORY）、`linkTarget` |
| GET | /api/mall/categories | 分类树（仅 status=1 启用分类） |
| GET | /api/mall/spus?pageNo=&pageSize=&categoryId=&keyword=&minPrice=&maxPrice=&sort= | 上架商品分页；**按分类筛选自动包含全部子分类**；每项带 `price`（最低 SKU 价）、`score`/`commentCount`/`soldCount`；`keyword` 同时模糊匹配名称与副标题（trim、≤32 字否则业务错误 M21）；`minPrice/maxPrice` 按**每个 SPU 的最低 SKU 价**过滤、可只给一端、倒挂或负价报错（M21）；`sort`：`newest`（默认，上新倒序）/`sales`（销量倒序，首页热销）/`priceAsc`/`priceDesc`，未知值回落默认（M21） |
| GET | /api/mall/spus/{id} | 上架商品详情，含 `skus`；下架商品返回业务错误 |

> 游客令牌 `role=GUEST`，可调用购物车/订单/支付等登录接口（数据按 userId 隔离），
> 但访问 `/api/admin/**` 会被拦截器拒绝（403）。管理端令牌 `role=ADMIN`，两者互不影响。

```bash
# 游客会话 → 加购 → 下单 示例
TOKEN=$(curl -s -X POST http://localhost:8081/api/mall/guest \
  -H 'Content-Type: application/json' -d '{"clientId":"demo-client"}' \
  | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["token"])')
curl -s -X POST http://localhost:8081/api/cart/items -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"skuId":1000,"quantity":1}'
```

## 错误码速查

| code | 含义 |
|------|------|
| 0 | 成功 |
| 400 | 参数错误（含 @Valid 校验失败，msg 带字段名） |
| 401 | 未登录或凭证失效 |
| 429 | 登录失败次数过多（5 次 / 15 分钟） |
| 500 | 系统繁忙（未知异常降级） |
| 1000 | 通用业务错误（如「请先删除子分类」「用户名或密码错误」复用 400 段） |

## 购物车（/api/cart，登录用户）

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | / | 购物车列表（含 SKU 名称/价格快照、库存、小计）；已下架/已删除的 SKU **不自动删除**，带 `invalid=true` 与 `invalidReason`（商品已下架 / 商品已不存在）返回 |
| POST | /items | 加购 `{skuId, quantity}`（同一 SKU 数量累加） |
| PUT | /items | 修改数量 `{skuId, quantity}`（1~999） |
| DELETE | /items/{skuId} | 移除单个购物项 |
| DELETE | /invalid | 清理失效商品：删掉全部已下架/已删除的 SKU，返回清理条数（有效商品不受影响） |
| DELETE | /clear | 清空购物车 |

失效商品只展示不参与结算：H5 购物车单列「失效商品」区，可逐行移除或一键清理；角标、合计、结算数量与全选只统计有效行。

存储：Redis Hash，key `yichen:cart:{userId}`。

## 订单（/api/orders，登录用户）

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | / | 购物车结算下单 `{skuIds:[], remark?, userCouponId?}` → 锁定库存 → 用券算价（`payAmount = totalAmount - couponAmount`）→ 待支付订单，并移除已购购物项；券在订单落库后 `lockToOrder` 条件更新，失败整单回滚 |

| GET | /?pageNo=&pageSize=&status=&afterSale=&keyword= | 我的订单分页；`afterSale=1` 只看有售后单的订单（买家 H5「售后」页签），列表行带 `afterSaleCount/afterSaleQuantity/afterSaleInProgress/afterSaleStatus`；`keyword` 同时模糊订单号与明细商品名（trim、≤32 字，超长报业务错误），与 `status/afterSale` AND 叠加；待支付行另带 `payDeadline = createdAt + timeout-minutes` 与 `payRemainSeconds`（不为负，其余状态为 null） |
| GET | /{id} | 订单详情（含明细，SKU 名称/价格为下单快照；含 `couponId/userCouponId/couponAmount/couponName`）；另返回 `packages[{seq,company,trackingNo,shipTime,itemCount,legacy,items[{orderItemId,skuId,skuName,quantity}]}]`、`shippedItemCount/allShipped`（包裹与发货进度，历史无包裹行时合成 `legacy` 包裹）与 `shipTime/shipCompany/shipNo/autoConfirmDays/autoConfirmAt`（首包裹摘要与自动确认）与 `finishTime/afterSaleWindowDays/afterSaleDeadline/afterSaleDaysLeft/afterSaleExpired`（售后期限）、`payDeadline/payRemainSeconds`（待支付倒计时）与 `timeoutMinutes`（超时分钟数，默认 30） |
| POST | /{id}/reorder | 再来一单：把该订单明细加回购物车，返回 `{added, addedQty, skipped:[{skuId,skuName,reason}]}`；下架（`sku.status!=1`）或可用库存（`stock - locked_stock`）≤0 的明细跳过，原数量超过可用库存时按可用库存加入；只写购物车，不锁库存、不建单、不用券；任意状态（含已取消/已退款）都可用 |
| PUT | /{id}/pay | 模拟支付快捷通道：内部走完整支付单流程（创建 mock 支付单+立即确认），返回支付单信息 |
| PUT | /{id}/cancel | 取消：待支付→已取消，回补库存 |
| PUT | /{id}/confirm | 确认收货：已发货→已完成，同一 UPDATE 写入 `finish_time`（售后期限锚点） |
| POST | /{id}/refunds | 申请售后（单品/多品）`{type:1\|2\|3, items:[{orderItemId,quantity,exchangeSkuId?}], reasonCode?, reason?, description?}`；`type=1` 仅退款、`2` 退货退款、`3` 换货（2/3 仅已发货/已完成可选）；退款金额由服务端按「SKU 单价 × 件数」重算，换货强制为 0；`reasonCode` 与 `reason` 至少传一个：传 code 时服务端按「存在 / 启用 / 适用当前类型」校验并用字典当前名称覆盖 `reason` 落快照（`oms_refund.reason_code` 存大写编码），只传 `reason` 时走自由文本老通道、`reason_code` 为 `NULL`；`exchangeSkuId` 仅换货生效，须与明细同 SPU、在售、非原 SKU；目标现价可低于或等于成交价（更低时按行汇总 `diffAmount` 待补发完成退回），高于成交价返回「比原规格贵，暂不支持补差价，请选择退货退款」 |
| POST | /{id}/refund | 整单退款快捷入口 `{reason, description?}`，等价 type=1 且覆盖全部剩余件数；金额取剩余实付 |
| GET | /{id}/refunds | 该订单的全部售后单（按 id 倒序，含明细、退货物流与换货补发物流 `reshipCompany/reshipTrackingNo/reshipTime`）；换货明细带 `exchangeSkuId/exchangeSkuName/exchangeSkuPrice`，单头带 `exchangeSummary`（如「白色 M → 黑色 L」）与差价三字段 `diffAmount/diffRefundNo/diffRefundTime` |
| GET | /{id}/refund | 该订单最近一条售后单（未申请过时 data 为 null） |
| PUT | /api/refunds/{id}/cancel | 撤销：仅 `0 待审核` 与 `4 待买家退货` 可撤销，订单退回申请前状态并释放额度 |
| PUT | /api/refunds/{id}/return | 买家填退货物流 `{company, trackingNo}`：`4 待买家退货 → 5 待商家收货`，一次性提交 |

订单号格式为 `Y` + 17 位毫秒时间 + 5 位序号（共 23 位）；唯一键碰撞时服务端自动换号重试最多 3 次。

库存不足时报错文案为 `库存不足：「SKU 名称」仅剩 N 件`（N 取自下单前的 SKU 快照，仅作提示；能否下单仍由 `lockStock` 条件 UPDATE 决定）。买家前台结算页会在进入时与提交前各比对一次购物车数量与可用库存，不足时禁用提交并提示余量。

## 管理端订单（/api/admin/orders）

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | /?pageNo=&pageSize=&status=&orderNo= | 全量订单分页，含游客订单；status 0~6，orderNo 模糊匹配；列表行带 `afterSaleCount/afterSaleQuantity/afterSaleInProgress/afterSaleStatus`（管理端「售后 N 件」标签与售后页跳转用） |
| GET | /{id} | 订单详情，不校验买家归属 |
| PUT | /{id}/cancel | 管理端取消待支付订单，回补库存 |
| PUT | /{id}/ship | 发货：已支付→已发货（首包裹）；body `{company, trackingNo, items?:[{orderItemId, quantity}]}`——承运商 1–32 字，运单号去空白转大写、4–64 位、仅 `[A-Z0-9-]`；`items` 省略 = 剩余未发全部，重复明细合并、超发提示「明细『x』已发 N 件，剩余 M 件」；已发货(2) 再调即追加包裹（不改状态与 `ship_time`，上限 20，超出提示「包裹数已达上限（20），请合并发货」），全部发完再调提示「订单已全部发货」；首包裹与状态、`ship_time` 同一条条件 UPDATE 原子写，状态已变返回「订单状态已变更，请刷新后重试」 |
| GET | /ship/import-template | 下载批量发货模板（**不走 `R<T>`**）：`text/csv;charset=UTF-8` + BOM + `Content-Disposition: ship-import-template.csv`，表头 `orderNo,company,trackingNo` + 2 行示例 |
| POST | /ship/import/preview | 批量发货预览（multipart `file`，只校验不落库）：单文件 ≤2MB、≤500 数据行，表头必须含三列（顺序无关、多余列忽略），**文件内 `orderNo` 与 `trackingNo` 各自不得重复**；返回 `{total,valid,invalid,totalItems,rows[]}`，行内 `line` 为逻辑行号、`orderId/orderStatus/statusText/itemCount/shippedItemCount` 仅在订单存在时有值，`message` 是不可发货的中文原因（`已部分发货，请在订单详情继续追加包裹` 提示改走单笔） |
| POST | /ship/import | 批量发货执行（multipart `file`）：**逐单独立事务、允许部分成功**，只做「整单发完」（一行 = 一个运单号 = 一个包裹 = 剩余全部件数）；返回 `{requested,succeeded,skipped,failed,items[]}`，`items` 保持文件行顺序，`result` 三分 `SUCCESS`/`SKIPPED`（状态预检不过、未下发 UPDATE）/`FAILED`（行数据有错、订单不存在、并发被抢）；已发货订单再提交判跳过，天然幂等 |

## 售后原因字典（M28）

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | /api/mall/refund-reasons?type=1\|2\|3 | **公开**（游客可用，已入 `PUBLIC_PATHS`）：只返回启用且适用该类型的项，按 `sort_no` 升序；字段固定 `code/name/typeScope/sortNo`（不暴露 `id/enabled`）；`type` 缺省或非法按 1（仅退款）处理且不报错 |
| GET | /api/admin/refund-reasons?enabled=&type= | 管理端字典（仅 ADMIN）：含停用项，按 `sort_no`、`id` 升序，行内带 `id/code/name/typeScope/scopeLabels[]/sortNo/enabled/updatedAt`，不分页 |
| POST | /api/admin/refund-reasons | 新增 `{code, name, typeScope, sortNo?}`：`code` 2~32 位字母数字下划线（大小写均可，保存转大写）且唯一；`typeScope` 1~7 位掩码；`sortNo` 0~999 缺省 999；新增默认启用 |
| PUT | /api/admin/refund-reasons/{id} | 编辑同上字段；允许改 `code` 与 `name`，历史单据的 `reason` 是申请当时快照，不回刷 |
| PUT | /api/admin/refund-reasons/{id}/status | 启停 `{enabled:0\|1}`：停用后买家下拉不再出现，历史单与已提交申请不受影响；字典不提供删除 |

申请时传 `reasonCode` 的四条错误：未知编码「售后原因不存在，请刷新后重试」、已停用「该售后原因已停用，请重新选择」、类型不适用「该售后原因不适用于当前售后类型」、code 与 reason 都不传「请选择退款原因」。

## 管理端售后（/api/admin/refunds，仅 ADMIN）

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | /?status=&type=&orderNo=&reasonCode=&pageNo=&pageSize= | 售后单分页，按 id 倒序；status `0 待审核 / 1 已退款 / 2 已拒绝 / 3 已撤销 / 4 待买家退货 / 5 待商家收货 / 6 待商家补发 / 7 换货完成 / 8 待买家补款`，type `1 仅退款 / 2 退货退款 / 3 换货`；`reasonCode` 精确筛原因编码，特殊值 `UNCLASSIFIED` 只出无编码的历史单 |
| GET | /summary?days=1\|7\|30 | 区间汇总（M28）：按 `apply_time` 左闭右开，返回 `range{days,start,end}`、`total{count,quantity,amount}`、`byType[3]{type,label,count,quantity,amount,share}`（恒三项）、`byReason[≤10]{code,name,count,quantity,amount,share}`（按单数降序，名称取字典当前名）、`unclassified{count,quantity,amount}`；份额按件数，`days` 非法回落 7 |
| GET | /{id} | 售后单详情：单据 + 明细行（换货明细含目标 SKU 三字段）+ 退货物流（公司/单号/寄出时间）+ 收货人/收货时间 + 换货补发物流（公司/单号/补发时间）+ `exchangeSummary` + 退差价三字段 + 申请前订单状态 |
| POST | /{id}/approve | 仅退款：抢状态 → 渠道退款 → 按明细回补库存（流水 `change_type=5`）→ 订单按额度判定；退货退款：只转 `4 待买家退货`，不退款、不回补库存 |
| POST | /{id}/receive | 确认收货：退货退款 `5 → 1` 并调渠道退款；换货 `5 → 6 待商家补发`，只按明细回补库存（流水 `change_type=6`），不退款、不写退款时间 |
| POST | /{id}/diff-pay/offline | 管理端标记线下已收款 `{note}`（必填备注）：无补款单则补建 `channel=offline`，`8→6` 放行补发 |
| POST | /{id}/reship | 换货补发 `{company, trackingNo}`（运单号 ≥4 位）：`6 → 7`，逐明细扣减库存（有目标 SKU 扣目标、否则扣原 SKU，流水 `change_type=7`，任一 SKU 不足整单回滚并提示目标规格名），并写入补发物流；若 `diffAmount > 0`，同一事务内按 `{refundNo}D` 调渠道退回差价并落 `diffRefundNo/diffRefundTime`，渠道失败整单回滚可重试 |
| GET | /{id}/diff-pay | 补款单查询（买家）：未到 `8` 或未发起时 `data` 为 null；已发起返回 `payNo/amount/status/statusLabel/payTime/payerNote/deadline` |
| POST | /{id}/diff-pay | 发起补款 `{channel}`：仅 `8 待买家补款` + 补收方向可用；复用未支付补款单，新建时调 `DiffPayGateway` 预下单，返回 `payNo/amount/deadline` 与渠道参数 |
| POST | /{id}/diff-pay/{payNo}/confirm | 买家确认补款 `{payNo, source}`：幂等；补款单 `0→1` 与售后单 `8→6` 同事务，返回到账时间 |
| POST | /{id}/reject | 拒绝 `{rejectReason}（必填）：待审核是「审核拒绝」，待收货是「验货不符」；都会释放额度、订单退回申请前状态，不退款不回补库存 |
| POST | /batch/approve | 批量同意（M45）`{ids:[...]}`：只处理 `0 待审核`，≤50 单、id 去重保序；**逐单独立事务、允许部分成功**，返回 `{requested,succeeded,skipped,failed,items:[{id,refundNo,result,statusAfter,message}]}`，`result` 为 `SUCCESS`（已按类型推进）/ `SKIPPED`（处理前状态已不符，未下发任何更新）/ `FAILED`（已尝试但业务失败，带原因）；金额/额度/库存/券与积分全部复用单笔实现 |
| POST | /batch/reject | 批量拒绝（M45）`{ids:[...], rejectReason}`：只处理 `0 待审核`，理由整批生效（2~200 字）；结果结构同上。「待商家收货」的验货不符仍走单笔拒绝 |
| POST | /batch/receive | 批量确认收货（M45）`{ids:[...]}`：只处理 `5 待商家收货`；退货退款→`1`，换货→`6` 或 `8`（按 `diff_direction` 由单笔服务决定）；结果结构同上 |

退款执行顺序是「先抢状态、再调渠道」：渠道失败时整笔事务回滚，退款单保持原状态可重试；渠道退款号按退款单号幂等，重复调用不产生二次资金流。售后单状态：`0 待审核 → 1 已退款 / 2 已拒绝 / 3 已撤销`，退货退款额外走 `0 → 4 → 5 → 1`，换货走 `0 → 4 → 5 → 6 → 7`（金额恒 0、不占退款额度、不改订单状态）；换规格时收货按原 SKU 回补、补发按目标 SKU 扣减，两笔流水 SKU 不同但订单号相同。

补收差价（M18）：目标更贵时方向为 2，差价 = Σ(目标现价 − 成交单价) × 件数；收货确认后 `5 → 8 待买家补款`（不转 6），买家 `POST /{id}/diff-pay` 发起 → `confirm` 或商家线下收款后 `8 → 6` 才能补发；补款单落 `oms_refund_pay`（`payNo={refundNo}P`，0→1 条件更新幂等，回调入口 `POST /api/payments/notify/diff/{channel}`），不改订单状态、不占 `refunded_amount`，无需退差价的凭证（`diff_refund_no` 恒空）；`8` 不可撤销/拒绝，超时 `diff-pay-timeout-hours` 默认 72h 仅提示。

退差价（M17）：只做「目标更便宜」，差价 = Σ(成交单价 − 目标现价) × 件数，`BigDecimal` 到分；申请时只落 `diff_amount` 不产生资金流，**补发完成（6→7）时**由 `RefundGateway` 原路退回，退款单号 `{refundNo}D` 幂等；差价不占 `oms_order.refunded_amount`、不改订单状态；撤销/拒绝/仅退款不产生差价退款；渠道失败整单回滚、`diff_refund_no` 为空可重试。

## 管理端看板（/api/admin/dashboard，M26）

| 方法 | 路径 | 鉴权 | 说明 |
|------|------|------|------|
| GET | /api/admin/dashboard?days=1\|7\|30 | ADMIN | 一次返回区间 KPI、环比、按天趋势、热销 Top 5、低库存 Top 10 与全量待办；`days` 缺省或非 1/7/30 一律回落 7，不报错 |
| GET | /api/admin/dashboard/shops?days=1\|7\|30 | ADMIN（仅 `tid=0` 平台超管） | M41 跨店运营看板：`range / total / shops[]`，每店身份 + 11 指标 + 四项待办；子店 403「仅平台超管可查看跨店看板」；`days` 非法回落 7 |

响应字段：

| 字段 | 口径 |
|------|------|
| `range` | `{days, label, startDate, endDate}`，`label` 为 今天 / 近 7 天 / 近 30 天，区间左闭右开且 `endDate` 就是今天 |
| `metrics` | `{gmv, netGmv, orders, paidOrders, aov, payRate, refundAmount, refundRate, newMembers, favorites, viewUsers, compare}`；GMV 按 `pay_time` 落区间且**含之后退款的单**，`netGmv = gmv - refundAmount`（不小于 0），`refundRate = refundAmount / gmv`，`payRate = paidOrders / orders`，`aov = gmv / paidOrders`；金额 2 位小数、比率 1 位小数 |
| `metrics.compare` | `{gmv, netGmv, paidOrders, aov}`，`(本期 - 上期) / 上期 * 100`，**上期为 0 返回 `null`**（前端显示「—」） |
| `prev` | 上一等长区间的指标（无 `compare`），供管理端自行对比 |
| `trend` | `[{date, orders, gmv}]`，点数等于区间天数、日期升序、末日为今天；两列都按 `pay_time` 归集 |
| `hotProducts` | `[{spuId, spuName, quantity, amount}]`，区间内已付款明细按 SPU 聚合件数取前 5 |
| `lowStock` | `[{skuId, skuName, spuName, available, locked}]`，`available = stock - locked_stock ≤ yichen.mall.dashboard.low-stock-threshold`（默认 10，`<0` 关闭），仅上架 SKU，按可售升序取前 10 |
| `todos` | `{pendingShip, pendingRefund, pendingReship, pendingDiffPay, lowStockCount}`，全量累计值，不随 `days` 变化 |
| `orderTotal` / `statusCounts` / `salesAmount` | 累计口径，路径与一期一致：状态分布 `{0..6}`（含 5 退款中 / 6 已退款）、累计交易额只算 status 1~3 实付 |

- 聚合整体放在 `yichen-mall-server` 的 `com.yichen.mall.dashboard`：模块依赖是 `member → trade → product`，交易模块反向读会员会成环，一期放在 trade 的 controller/service 已删除。
- 全部为数据库聚合，不受列表分页影响；不提供自定义日期、导出与推送。

### 跨店看板字段口径（M41）

| 字段 | 口径 |
|------|------|
| `range` | 与单店看板同源（`DashboardRange`）：`{days, label, startDate, endDate}`，左闭右开、`endDate` 为今天 |
| `total.todos` | `{waitShip, refundPending, waitReship, waitDiffPay, expiringShops}`（`expiringShops` = 临期店铺数，等于 `shops` 中 `expiringSoon` 的行数） |
| `total` | `{gmv, netGmv, refundAmount, refundRate, orders, paidOrders, aov, newMembers, memberTotal, onSaleSpus, todos}`，各店求和；`refundRate` 与 `aov` 按**汇总值重算**（不对各店比率求平均），`total.gmv` 恒等于 `Σ shops[].gmv` |
| `shops[]` | `{id, code, name, platform, status, expired, initialized, expireAt, expireDaysLeft, expiringSoon, gmv, netGmv, refundAmount, refundRate, orders, paidOrders, aov, newMembers, memberTotal, onSaleSpus, todos}`；`newMembers` 是区间新增、`memberTotal`/`onSaleSpus` 是全量；`initialized=false` 表示该店未 bootstrap 主数据；到期三字段与店铺列表同口径（M42） |
| 排序 | `GMV desc → 净 GMV desc → ID asc` |
| 范围 | 包含已停用、已到期、未初始化店铺：停用只让 `status=0`，指标照常返回 |

- 每店指标复用单店看板的同一次聚合（`TenantContext.call` 逐店），所以两处数字必然一致；不提供跨店钻取、导出与历史快照。

## 支付（/api/payments，M3）

支付流程：`POST /api/payments` 创建支付单 → 渠道预下单返回 `payParams` → 渠道回调/手动确认 → 幂等落账 → 驱动订单状态机与库存扣减。

> **并发幂等**：确认时以 `SELECT ... FOR UPDATE` 对支付单加排他行锁，同一支付单的并发回调被串行化；
> 先到者提交后，后到者以当前读看到 `SUCCESS` 直接返回，不会重复驱动订单状态机或重复扣减库存。

| 方法 | 路径 | 鉴权 | 说明 |
|------|------|------|------|
| POST | / | 登录 | 创建支付单 `{orderId, channel}`；同订单已有待支付记录则复用 |
| POST | /{payNo}/confirm | 登录 | 确认支付（模拟渠道手动确认）；**仅能确认本人支付单**，幂等，重复确认返回成功 |
| GET | /{payNo} | 登录 | 支付单详情（校验归属） |
| POST | /notify/{channel} | **放行** | 渠道异步回调 webhook；渠道自行验签。MOCK 报文：`{"payNo","amount","timestamp","nonce","sign"}`，响应 `success` |

> **安全边界**：用户主动确认与渠道回调确认已拆成两条独立 Service 路径。用户侧用户 ID 来自 JWT 上下文并校验支付单归属；回调侧无登录态，安全性由渠道验签保证。MOCK 渠道签名原文为 `payNo|amount|timestamp|nonce`（amount 归一为去尾零写法，如 `39.90`→`39.9`），`sign` 为 HMAC-SHA256 hex；`POST /api/payments` 的 `payParams.notifyParams` 给出完整五字段，`payParams.notifyBody` 是可直接回放的 JSON 串。密钥由 `MOCK_PAY_SIGN_SECRET` 配置，`MOCK_PAY_VERIFY_SIGN=false` 可临时关闭验签做本地调试。
>
> **回调校验三道关**：① 签名（含金额，篡改金额必然验签失败）；② 时间戳与服务器偏差 ≤ `yichen.mall.payment.mock.notify-tolerance-seconds`（默认 300 秒，超窗视为过期报文）；③ 金额一致性（与支付单 `amount` 用 BigDecimal 比较，不一致直接 400，不动订单状态）。随机串 `nonce` 走 Redis `SETNX pay:notify:{channel}:{nonce}`（TTL 10 分钟）去重，重复回调抛「重复的支付回调」；支付单已成功时直接返回 `success` 保留渠道重试语义。

支付渠道（策略模式，`PaymentChannel` 接口）：`mock`（模拟支付，已实现 HMAC 回调验签）/ `wechat`、`alipay`（占位，prepay 抛"尚未接入"）。

支付单状态（oms_pay_record.status）：`0待支付 1成功 2失败 3已关闭`。订单已取消/超时后确认支付 → 支付单自动转已关闭并拒绝。

## 会员体系（/api/member/**，需会员令牌）

会员注册/登录**免鉴权**（`/api/member/auth/{register,login}` 在 WebMvcConfig 放行），其余均要求 JWT 里 `role=MEMBER`；管理员令牌访问会 403。注册/登录请求可带 `guestToken`（游客 clientId），成功后游客的购物车与订单自动迁移到会员 ID，返回体里的 `mergedCartLines` / `mergedOrders` 是迁移条数。

### 注册与登录（/api/member/auth）

| 方法 | 路径 | 鉴权 | 说明 |
|------|------|------|------|
| POST | /register | **放行** | `{phone, password, nickname?, guestToken?}`；手机号 `1[3-9]\d{9}` 且未注册，密码 6-32 位，昵称 ≤32。返回 `{accessToken, expireMinutes, member, mergedCartLines, mergedOrders}` |
| POST | /login | **放行** | `{phone, password, guestToken?}`；失败同样计入登录限流（5 次锁 15 分钟）。返回体同注册 |
| PUT | /password | MEMBER | 修改密码 `{oldPassword, newPassword}`，新密码 6-32 位且不能与原密码相同 |

### 会员资料（/api/member）

| 方法 | 路径 | 鉴权 | 说明 |
|------|------|------|------|
| GET | /profile | MEMBER | 当前会员信息（手机号、昵称、头像、性别、注册时间） |
| PUT | /profile | MEMBER | `{nickname?, avatar?, gender?}`；昵称 ≤32、头像 ≤255 |

### 收货地址簿（/api/member/addresses）

| 方法 | 路径 | 鉴权 | 说明 |
|------|------|------|------|
| GET | / | MEMBER | 本人地址列表，默认地址排前 |
| POST | / | MEMBER | `{receiverName, receiverPhone, province, city, district, detail, isDefault?}` |
| PUT | /{id} | MEMBER | 全量更新同上字段 |
| DELETE | /{id} | MEMBER | 逻辑删除，仅本人地址 |
| PUT | /{id}/default | MEMBER | 设为默认（同会员其余地址自动取消默认） |

> 地址只做会员自助管理；下单时选择的地址会被快照进订单（`receiver_*` 字段），后续改地址不影响历史订单。

## 买家上传（/api/files，登录用户）

| 方法 | 路径 | 鉴权 | 说明 |
|------|------|------|------|
| POST | /upload | 任意登录态 | multipart：`file` + `subDir`（**仅 `comment`**，评价配图）。返回 `{url, originalName, size}`，`url` 可直接填进评价的 `images`。限 PNG/JPG/GIF/WebP、≤5MB、魔数校验、每用户每小时 60 次；提交评价时 `images` 的地址必须来自本站存储（见「商品评价」） |

## 商品评价（/api/comments、/api/mall/spus、/api/admin/comments）

订单完成后（状态=3）可对每条订单明细评价一次；`order_item_id` 唯一约束防重复。评价提交后默认直接显示（status=1），管理端可隐藏（status=2）或回复，隐藏后前台列表与评分汇总同步剔除。

| 方法 | 路径 | 鉴权 | 说明 |
|------|------|------|------|
| POST | /api/comments | 登录 | 提交评价 `{orderItemId, score(1-5), content, images?, anonymous?}`；仅本人已完成订单明细，一条仅一次（并发重复提交由唯一索引兜底为业务错误）；`images` 最多 3 张且必须是本站上传地址 |
| GET | /api/comments/order/{orderId} | 登录 | 该订单各明细评价状态，用于渲染「去评价/已评价」 |
| GET | /api/mall/spus/{spuId}/comments | 放行 | 公开评价分页（M27）；`filter=all\|image\|positive(≥4 星)\|negative(≤2 星)`，非法值回落 `all`；旧参数 `withImage=true` 仍生效且等价 `image` |
| GET | /api/mall/spus/{spuId}/comment-summary | 放行 | 评分汇总：均分/条数/星级分布/好评率/有图数 |
| GET | /api/admin/comments/summary | ADMIN | 店铺级汇总（M27）：`total/visible/hidden/replied/pendingReply/withImage/avgScore/positiveRate/dist{star1..star5}/last7Days`；均分、好评率、星级分布、待回复只算显示中，总数/有图/近 7 天含已隐藏，1 位小数 HALF_UP，永不随列表筛选变化 |
| GET | /api/admin/comments | ADMIN | 后台分页（M27 改绑 `CommentQuery`）：`status`(1/2)、`spuId`、`keyword`（评价内容/昵称/商品名）、`score`(1~5)、`replied`(true/false，false=待回复即 reply 为空)、`withImage`、`from`/`to`(创建日期 yyyy-MM-dd，含两端)；条件 AND、排序 `id DESC`；`from > to` 报「开始日期不能晚于结束日期」，`score` 越界报「评分只能是 1~5」 |
| PUT | /api/admin/comments/{id}/status | ADMIN | 显示/隐藏 `{status:1\|2}`，商品评分同步重算 |
| PUT | /api/admin/comments/{id}/reply | ADMIN | 商家回复 `{reply}` |

- 昵称口径：会员显示昵称、`anonymous=true` 显示「匿名用户」、游客显示「游客用户」。
- 评分回写：商品详情与列表卡片返回 `score`（均分）与 `commentCount`（评价数），均随审核状态实时重算。

## 优惠券（/api/mall/coupons、/api/coupons、/api/admin/coupons，M22）

两种券：`type=1` 满减（`thresholdAmount` 门槛 + `discountAmount` 减额）、`type=2` 折扣（`discountRate` 如 0.85 + 可选 `discountCap` 封顶）。优惠额取整到分、先封顶再收敛「实付 ≥ 0.01 元」，落在 `oms_order.coupon_amount`。

| 方法 | 路径 | 鉴权 | 说明 |
|------|------|------|------|
| GET | /api/mall/coupons | 放行（可选登录） | 领券中心：只返回启用且 `startTime <= now < endTime` 的模板，按门槛升序；每项带 `faceText`（如「¥10」「8.5折」）、`ruleText`（「满 ¥100 可用」/「无门槛」）、`claimed`（登录会员是否已领）、`remaining`（余量） |
| POST | /api/coupons/{id}/claim | 登录（仅 MEMBER） | 领取：校验启用/发放期/余量/重复领取，成功后 `issuedCount` 自增、`expireAt` 固化为模板 `endTime`；游客提示「请先登录会员后再领取优惠券」 |
| GET | /api/coupons/mine?status= | 登录 | 我的券，`status`：0 未使用 / 1 已使用 / 2 已过期（留空全部）；查询前先懒过期；含 `userCouponId`、`expireAt`、`orderId` |
| GET | /api/coupons/usable?amount= | 登录 | 结算可用券：按商品总额逐张给出 `usable`、`reason`（不可用原因）与试算 `discount` |
| GET | /api/admin/coupons?pageNo=&pageSize=&status=&keyword= | ADMIN | 模板分页（`status` 1 启用 / 0 停用，`keyword` 名称模糊），行带 `issuedCount/remaining/faceText/ruleText` |
| POST | /api/admin/coupons | ADMIN | 新建 `{name, type, thresholdAmount, discountAmount?|discountRate?, discountCap?, totalCount, startTime, endTime}`；满减额不得高于门槛、折率需 ∈(0,1)、总量 1–100000、结束须晚于开始 |
| PUT | /api/admin/coupons/{id} | ADMIN | 编辑（类型不可改、总量不能小于已领数；改有效期只影响之后领取） |
| PUT | /api/admin/coupons/{id}/status | ADMIN | 上下架 `{status:1|0}`；停用后不可领取，已领的券仍可用到到期 |

- 退券口径：取消订单、超时关单、**整单退款完成**退券（已使用 → 未使用，过期的置过期）；部分退款与换货不退券。
- 反向约束：领券中心与领取都要求券在发放期内，未开始的券不展示也不可领；下单时校验券归属、状态、有效期与门槛，同一张券不能重复使用。

## 收藏与浏览足迹（/api/favorites、/api/footprints，M24）

仅登录会员（`role=MEMBER`）；游客调用返回业务错误 `code 1000`（「请先登录会员后再收藏」/「…后再使用浏览足迹」）。两张表唯一键都带 `deleted`，所以「取消后重新收藏」「清空后重新访问」都会插入新行，历史行保留。

| 方法 | 路径 | 鉴权 | 说明 |
|------|------|------|------|
| POST | /api/favorites/{spuId} | MEMBER | 加入收藏，幂等（重复收藏吞唯一键冲突不报错）；返回 `{spuId, favorited:true, favoriteCount}`；商品不存在报「商品不存在」 |
| DELETE | /api/favorites/{spuId} | MEMBER | 取消收藏（条件逻辑删除），本来没收藏也返回成功 `favorited:false` |
| GET | /api/favorites/status?spuId= | MEMBER | 详情页按钮状态：`{spuId, favorited, favoriteCount}`，`favoriteCount` 为该会员当前收藏总数 |
| GET | /api/favorites?pageNo=&pageSize= | MEMBER | 我的收藏分页，按收藏时间倒序（`id DESC` 兜底）；行带 `favoriteId/favoritedAt/name/subTitle/mainImage/price/soldCount/status/onSale` |
| POST | /api/footprints/{spuId} | MEMBER | 记录浏览，返回 `{spuId, recorded}`；同一商品只留一行、重复浏览刷新 `viewedAt` 并累加 `viewCount`；下架/不存在返回 `recorded:false`（不落库不报错）；写完按每人 200 条裁剪 |
| GET | /api/footprints?pageNo=&pageSize= | MEMBER | 我的足迹分页，按最近浏览倒序；行带 `footprintId/viewedAt/viewCount` 与商品字段 |
| DELETE | /api/footprints | MEMBER | 清空足迹（逻辑删除当前会员全部有效行），返回 `{cleared}` |

- 价格口径：列表 `price` 取该 SPU 最低 SKU 价（`MIN(pms_sku.price) WHERE deleted=0 AND tenant_id=0`），与 `GET /api/mall/spus` 列表价、价格筛选排序同一表达式，不另算。
- 下架与删除：SPU 下架时行照常返回并带 `onSale=false`（前端置灰、不可进详情）；SPU 被逻辑删除时返回「商品已失效」占位行，前端仍可取消收藏。
- 不做：降价/到货提醒、收藏分组与分享、足迹筛选报表、管理端收藏页、游客本地收藏、跨设备合并。

## 物流轨迹（/api/orders/{id}/traces、/api/admin/orders/{id}/traces，M25）

按包裹返回节点，读时懒同步：包裹 `trace_synced_at` 为空或早于 10 分钟（`yichen.mall.logistics.refresh-minutes`）才调渠道，已有 `SIGNED` 的包裹不再拉；节点唯一键 `(package_id, node_time, status_code)` 保证重复同步不膨胀。

| 方法 | 路径 | 鉴权 | 说明 |
|------|------|------|------|
| GET | /api/orders/{id}/traces | 登录本人订单 | 返回 `{orderId, orderNo, packages:[...], added}`；每个包裹含 `packageId/packageNo/seq/company/trackingNo/shipTime/itemCount/legacy/signed/syncedAt/statusCode/statusText/nodes[]`，`nodes` 按时间倒序、同时间按 `SIGNED > DELIVERING > TRANSIT > PICKED > EXCEPTION` 兜底；未发货返回空数组，他人订单报「订单不存在」，历史订单（无包裹行）返回 `legacy=true` 占位包裹与空节点 |
| GET | /api/admin/orders/{id}/traces | ADMIN | 同结构，不限买家归属 |
| POST | /api/admin/orders/{id}/traces/sync | ADMIN | 忽略 10 分钟节流强制同步，已签收包裹仍跳过；`added` 为本次新增节点数 |

- 节点状态只有 `PICKED / TRANSIT / DELIVERING / SIGNED / EXCEPTION`；`statusText` 对应 已揽收 / 运输中 / 派送中 / 已签收 / 异常，无节点时按 `shipTime` 给「已发货，等待揽收」。
- 只展示、不改订单状态：签收不触发自动确认（仍由 `AutoConfirmTask` 发货满 N 天负责）；订单列表不返回轨迹。

## 退货物流轨迹（/api/refunds/{id}/return-traces，M38）

按售后单返回退货节点，读时懒同步：`oms_refund.return_trace_synced_at` 为空或早于 10 分钟（`yichen.mall.logistics.refresh-minutes`，`<=0` 关闭节流）才调渠道；节点唯一键 `(refund_id, node_time, status_code)` 保证重复同步不膨胀；**终态是商家确认收货（`receive_time` 非空）**，已收货不再拉渠道。

| 方法 | 路径 | 鉴权 | 说明 |
|------|------|------|------|
| GET | /api/refunds/{id}/return-traces | MEMBER 本人 | 返回 `{refundId, refundNo, refundType, company, trackingNo, returnTime, receiveTime, received, trackable, syncedAt, statusCode, statusText, nodes[], added}`；非本人报「售后单不存在」 |
| GET | /api/admin/refunds/{id}/return-traces | ADMIN | 同结构，不限买家归属 |
| POST | /api/admin/refunds/{id}/return-traces/sync | ADMIN | 忽略节流强制同步，已收货仍跳过；`added` 为本次新增节点数 |

- 可查条件：`refundType ∈ {2,3}`（退货退款 / 换货）且 `returnTrackingNo` 与 `returnTime` 均非空；不满足时 `trackable=false`，`statusText` 按场景兜底：仅退款 →「仅退款无需寄回」、无单号 →「尚未填写退货单号」、有单号无寄出时间 →「等待买家寄出」、已寄出但渠道无节点 →「已寄出，等待揽收」。
- 退货语境文案：`PICKED → 买家已寄出`、`TRANSIT → 运输中`、`DELIVERING → 派送中`、`SIGNED → 商家已签收`、`EXCEPTION → 异常`；无节点且有单号时「已寄出」。
- 与发货轨迹一样只展示不改状态：商家签收节点**不会**自动触发「确认收货」，必须人工验货；售后列表不返回轨迹。

## 运费与包邮规则（M29）

| 方法 | 路径 | 鉴权 | 说明 |
|------|------|------|------|
| POST | /api/orders/estimate | 登录（游客令牌亦可） | 结算试算：`{skuIds:[], userCouponId?}` → `{totalAmount, couponId, userCouponId, couponName, couponAmount, freightAmount, payAmount, freightRule}` |
| GET | /api/admin/freight-rule | ADMIN | 读当前规则；无记录时 `data` 为 `null` |
| PUT | /api/admin/freight-rule | ADMIN | 保存规则：`{name, freeThreshold, baseFee, enabled, sortNo?}` |

- **金额口径**：`payAmount = totalAmount − couponAmount + freightAmount`；`freightRule` 为 `{freightAmount, name, freeThreshold, baseFee, freeShipping, freightText}`，`freightText` 是买家可见文案（`全店免运费` / `已满 99 元包邮` / `满 99 元包邮，未满收 8 元运费`），前端不再自己拼。
- **唯一算法**：`FreightRuleService.freightOf` —— `freeThreshold <= 0 || 商品额 >= freeThreshold ? 0 : baseFee`；`current()` 取 `enabled=1` 中 `sort_no, id` 最小的一条，**无启用规则 = 全店免运费**（不报错、不阻断下单）。
- **试算是只读的**：数量取购物车，只校验 SKU 在售与 `stock - locked_stock` 可售量，不锁库存、不落订单、不锁券；`userCouponId` 不合法时按券务错报错。
- **规则校验**：`name` 必填 ≤32 字、`freeThreshold` 0~999.99、`baseFee` 0~999.99、`enabled` 只收 0/1（否则「启用状态不正确」）；`freeThreshold=0` 时保存会把 `baseFee` 归零；返回含 `id / permanentFree / previewText / updatedAt`，`permanentFree` 为「门槛为 0 **或** 基础运费为 0」。
- **售后口径**：额度上限 = `payAmount − freightAmount`（`Order.goodsPayable()`），运费不占额度；部分退款 / 退货退款 / 换货**不退运费**，本次申请覆盖订单剩余全部件数（订单进「已退款」）后由 `markRefundedFreight` 条件更新写 `refunded_freight`（`WHERE refunded_freight = 0`，幂等）；订单详情/列表/下单返回 `freightAmount`、`refundedFreight`。
- **看板 GMV** 仍按 `SUM(pay_amount)` 归集，因此现在含运费；净 GMV 扣的是区间退款额（商品额部分）。

## 满减活动（M30）

| 方法 | 路径 | 鉴权 | 说明 |
|------|------|------|------|
| GET | /api/mall/promotions | 公开 | 只返回进行中的活动（已停用 / 未开始 / 已结束都不出），按 `sort_no, id` 升序；每项 `{id, name, startTime, endTime, previewText, tiers:[{thresholdAmount, discountAmount, text}]}` |
| GET | /api/admin/promotions?enabled=&state= | ADMIN | 列表含停用项，带 `stateText`（进行中 / 未开始 / 已结束 / 已停用）与档位；`state` 取 `running / upcoming / ended / disabled`，非法值不报错只是筛不出 |
| POST | /api/admin/promotions | ADMIN | 新建：`{name, startTime, endTime, enabled, sortNo?, tiers:[{thresholdAmount, discountAmount}]}`，返回活动 id |
| PUT | /api/admin/promotions/{id} | ADMIN | 编辑：档位整组覆盖（旧档位逻辑删后重插），历史订单金额是快照不受影响 |
| PUT | /api/admin/promotions/{id}/status | ADMIN | 启停：`{enabled: 0|1}`，只停用不删除 |
| GET | /api/mall/flash-sales | 公开 | 只返回启用且处在时间窗内的活动，按 `sort_no, id` 升序；每项 `{id, name, startTime, endTime, items:[{skuId, skuName, spuId, spuName, originPrice, promoPrice}]}` |
| GET | /api/admin/flash-sales?enabled=&state= | ADMIN | 列表含停用项，带 `stateText`（进行中 / 未开始 / 已结束 / 已停用）与明细（含 `price / discount`）；`state` 取 `running / upcoming / ended / disabled` |
| POST | /api/admin/flash-sales | ADMIN | 新建：`{name, startTime, endTime, enabled, sortNo?, items:[{skuId, promoPrice}]}`，明细 1~50；促销价 ≥ 0.01 且低于原价，同 SKU 时间窗不得与生效活动重叠 |
| PUT | /api/admin/flash-sales/{id} | ADMIN | 编辑：明细整组覆盖；历史订单金额与活动名是快照不受影响 |
| PUT | /api/admin/flash-sales/{id}/status | ADMIN | 启停：`{enabled: 0|1}`，只停用不删除 |

- **命中规则**：`PromotionService.hit(商品额)` —— 候选是 `enabled=1 且 start_time <= now < end_time`；每条活动取「门槛不超过商品额的最高档」（多档不累加），**一单只命中一条活动的一档**，取减免额最大者，同额按 `sort_no, id` 靠前者；减免额自身以 `total − 0.01` 为上限。没有命中返回 `null`。
- **金额口径**：`payAmount = totalAmount − promotionAmount − couponAmount + freightAmount`；券门槛仍看**原始商品额**，券额上限改为 `totalAmount − promotionAmount − 0.01`；`goodsPayable = payAmount − freightAmount`，售后侧无新增逻辑。
- **返回字段**：试算与下单新增 `promotionId / promotionName / promotionAmount / promotionRule{promotionId, name, tierThreshold, discount, text}`，订单详情与列表同样返回；`/api/coupons/usable` 新增可选 `promotionAmount`，用于把券额按「商品额 − 活动」封顶。
- **校验**：名称 1–32 字且不与其它活动重名、`startTime` 与 `endTime` 必填且结束晚于开始与当前时间、档位 1~5 条、门槛与减免均 > 0 且**减免小于门槛**、同活动门槛不重复、`enabled` 只收 0/1（否则「启停状态不合法」）。
- **下单快照**：`oms_order.promotion_id / promotion_name / promotion_amount` 是下单当时的快照，活动改名或改档都不回刷历史订单；种子「演示满减」默认 `enabled=0`，不参与任何算价。

## 会员等级与积分（M32）

| 方法 | 路径 | 鉴权 | 说明 |
|------|------|------|------|
| GET | /api/mall/member-levels | 公开 | 只返回启用档位，按 `growthMin` 升序；每项 `{code, name, growthMin, pointRate, text}` |
| GET | /api/admin/member-levels | ADMIN | 列表含停用项与 `enabled / sortNo / id` |
| POST | /api/admin/member-levels | ADMIN | 新建：`{code, name, growthMin, pointRate, sortNo?}`，返回 id；code 保存转大写 |
| PUT | /api/admin/member-levels/{id} | ADMIN | 编辑（不校验 `enabled`，启停走 status 接口） |
| PUT | /api/admin/member-levels/{id}/status | ADMIN | 启停：`{enabled: 0|1}` |
| GET | /api/admin/members?keyword=&levelCode=&page=&size= | ADMIN | 会员列表：keyword 模糊手机号与昵称（trim、≤32 字），levelCode 按成长值区间筛（`[本档门槛, 下一档门槛)`），行带 `levelName / growth / points / lockedPoints` |
| GET | /api/admin/members/{id} | ADMIN | 会员详情：`{profile, points, logs}`（points 同 /api/member/points，logs 最近 20 条） |
| GET | /api/member/points | MEMBER | 我的积分：`{points, lockedPoints, availablePoints, growth, rate, enabled, levelCode, levelName, pointRate, nextLevelCode, nextLevelName, nextGrowthMin, growthGap, progress}` |
| GET | /api/member/points/logs?pageNo=&pageSize=&type= | MEMBER | 积分流水，`type` 1 获取 / 2 抵扣 / 3 退回 / 4 扣回 / 5 评价奖励（不传为全部）；行 `{id, type, typeText, points, balanceAfter, orderNo, remark, createdAt}` |

- **等级现算**：`MemberLevelService` 取「启用档位中 `growth_min <= growth` 的最高一档」，下一档为 `growth_min > growth` 的最小一档；等级、进度、缺口全部现算，会员表不落等级列。
- **金额口径**：`payAmount = totalAmount − promotionAmount − couponAmount − pointsAmount + freightAmount`；`pointsAmount = pointsUsed / rate`（默认 100 分抵 1 元）；`pointsUsed` 恒为 `rate` 整数倍，上限 `min((商品额 − 满减 − 券 − 0.01) 取整, 可用积分)`，抵扣后实付至少 0.01；`goodsPayable = payAmount − freightAmount`，售后侧零新增逻辑。
- **试算与下单**：`POST /api/orders/estimate` 与 `POST /api/orders` 支持可选 `pointsUsed`；estimate 额外返回 `pointsUsed / pointsAmount / availablePoints / maxPoints`（`maxPoints` 已按上限与可用积分取小并取整），服务端会把超限或非整数倍的入参收敛后回写，前端以返回值为准。游客传 `pointsUsed` 直接报「游客暂不支持积分抵扣」。
- **积分生命周期**：下单只冻结 `locked_points`（可用不足抛「积分可用额度不足」并回滚整单，不写流水）；支付成功冻结转扣减（流水 2，`-pointsUsed`）并按 `FLOOR((pay − freight) × 当时等级倍率)` 发放（流水 1），`growth += FLOOR(pay − freight)`，订单写 `earned_points`；取消/超时释放冻结；整单退款退回 `pointsUsed`（流水 3）并扣回 `earned_points` 与成长值（流水 4，`GREATEST` 不为负）；部分退款与换货不动积分。积分结算失败只 warn，不阻断支付。
- **校验**：`code` 字母数字下划线（保存转大写）、`name` ≤32 字、`growthMin >= 0` 且不可与其它档重复、`pointRate ∈ (0, 10]`、`enabled` 只收 0/1。

## 评价激励（M33）

| 方法 | 路径 | 鉴权 | 说明 |
|------|------|------|------|
| GET | /api/mall/comment-reward | 公开 | 买家提示：`{enabled, basePoints, imagePoints, maxPoints, text}`；无启用规则或已停用时 `enabled:false`、各项 0、`text:""` |
| GET | /api/admin/comment-reward-rule | ADMIN | 规则详情（含停用项）：`{id, name, basePoints, imagePoints, sortNo, enabled, maxPoints, previewText, updatedAt}`；无记录 `data: null` |
| PUT | /api/admin/comment-reward-rule | ADMIN | 保存（主数据式 upsert）：`{name, basePoints, imagePoints, enabled, sortNo?}`，返回同详情结构 |
| POST | /api/comments | MEMBER / GUEST | 返回体 `{id, rewardPoints}`（M33 由 `id` 改为对象）：会员按规则发放，游客恒 0 |
| GET | /api/admin/comments | ADMIN | 行新增 `rewardPoints`（该条评价实际发放的积分，0 表示未奖励） |

- **规则单表**：`mkt_comment_reward_rule`（`name` / `base_points` / `image_points` / `sort_no` / `enabled`），种子「评价有礼 10 / 20 启用」；`CommentRewardRuleService.current()` 取启用项中 `sort_no, id` 最小者，`adminDetail()` 取任意一条（便于停用后原样启用）。
- **奖励口径**：`reward = basePoints + (带图 ? imagePoints : 0)`，**只看有无图、不看星级**；只发给会员（游客评价正常入库，`rewardPoints` 为 0）；一条明细只能评一次，天然幂等；只加余额不加成长值；隐藏 / 删除 / 整单退款都不回收；规则停用即刻不发、买家端不再提示。
- **文案三形态**（后端 `textOf`，管理端预览与 H5 提示同一口径）：双奖励「评价可得 B 积分，带图再 +I」/ 只文字「评价可得 B 积分」/ 只带图「带图评价可得 I 积分」；两项皆 0 不允许保存。
- **发放时机**：评价落库后 `grantReward` → `PointService.grantCommentReward`（`ensureAccount` → `earn` → 写 `ums_point_log(type=5)`）→ 成功才回写 `pms_comment.reward_points`；发放异常只 warn，不回滚评价、不影响接口返回。
- **校验**：`name` 1~32 字（保存 trim）、`basePoints` / `imagePoints` 各自 0~10000 且不可同时为 0、`sortNo` 0~9999（留空默认 10）、`enabled` 只收 0/1。

## 会员签到（M34）

| 方法 | 路径 | 鉴权 | 说明 |
|------|------|------|------|
| GET | /api/mall/sign-in/rule | 公开 | 规则与文案：`{enabled, basePoints, cycleDays, cycleBonus, maxDailyPoints, text}`；停用时 `enabled:false`、各项 0、`text:""` |
| GET | /api/member/sign-in | MEMBER | 签到面板：`{rule, today, todaySigned, continuousDays, totalDays, todayPoints, nextPoints, nextBonusDays, monthSignedCount, monthDates[]}` |
| POST | /api/member/sign-in | MEMBER | 签到：`{points, basePoints, bonusPoints, continuousDays, todaySigned, nextBonusDays, totalDays}`；重复签到报「今天已经签到过了」、停用报「签到活动已关闭」 |
| GET | /api/admin/sign-in-rule | ADMIN | 规则详情：`{id, name, basePoints, cycleDays, cycleBonus, sortNo, enabled, maxDailyPoints, previewText, todayCount, updatedAt}` |
| PUT | /api/admin/sign-in-rule | ADMIN | 保存（主数据式 upsert）：`{name, basePoints, cycleDays, cycleBonus, enabled, sortNo?}`，返回同详情结构 |

- **规则单表**：`mkt_sign_in_rule`（`name` / `base_points` / `cycle_days` / `cycle_bonus` / `sort_no` / `enabled`），种子「每日签到 5 / 7 / 20 启用」；`SignInService.current()` 取启用项中 `sort_no, id` 最小者。
- **签到记录**：`ums_member_sign_in` 每人每天一行，唯一键 `uk_sign_in_member_date(tenant_id, member_id, sign_date)` 兜底重复签到；落 `continuous_days` 与 `base_points` / `bonus_points` / `reward_points` 三个快照。`today` 为东八区自然日字符串（`yichen.mall.sign-in.zone`，默认 `Asia/Shanghai`）。
- **奖励口径**：`reward = basePoints + (continuousDays % cycleDays == 0 ? cycleBonus : 0)`；连续天数只查昨天一条（有则 `+1`，无则从 1 重新算）；**只加积分余额不加成长值**；发放失败只 warn，记录保留、快照收敛 0。
- **文案三形态**（后端 `textOf`，管理端预览与 H5 提示同一口径）：双奖励「每天签到 +B 积分，连签 N 天再 +C」/ 只基础「每天签到 +B 积分」/ 只周期「连签 N 天可得 C 积分」；两项皆 0 不允许保存。
- **校验**：`name` 1~32 字、`basePoints` / `cycleBonus` 各自 0~10000 且不可同时为 0、`cycleDays` 1~30、`sortNo` 0~9999（留空默认 10）、`enabled` 只收 0/1。

## 积分兑换优惠券（M35）

| 方法 | 路径 | 鉴权 | 说明 |
|------|------|------|------|
| GET | /api/mall/point-exchanges | 公开 | 兑换列表：只出启用配置且在发放期内的券，含 `id/couponId/couponName/faceText/ruleText/points/remaining/totalCount/issuedCount/expireAt/sortNo/soldOut/status`；登录后多 `owned`（未登录恒 `false`） |
| POST | /api/point-exchanges/{id}/exchange | MEMBER | 兑换：返回 `{points, balance, couponId, couponName, faceText, ruleText, userCouponId, expireAt}` |
| GET | /api/admin/point-exchanges | ADMIN | 全部配置（含停用），行带 `couponInvalid`（券已停用/过期/被删） |
| POST | /api/admin/point-exchanges | ADMIN | 新建：`{couponId, points, sortNo?, enabled?}`；同一张券只能配一次 |
| PUT | /api/admin/point-exchanges/{id} | ADMIN | 编辑：只改 `points/sortNo/enabled`；传不同 `couponId` 报「不支持更换优惠券，请删除后重新创建」 |
| PUT | /api/admin/point-exchanges/{id}/status | ADMIN | 启停：body `{enabled: 0|1}` |

- **配置表只管「多少分换哪张券」**：`mkt_point_exchange`（`coupon_id` / `points` / `sort_no` / `enabled`），券的面额、门槛、有效期、发行量仍由 `mkt_coupon` 管；V29 只建表加列、**不预置配置**（V17 未内置券模板）。
- **兑换顺序**：校验配置 → 校验券（`CouponService.issue`）→ 本人已持有则拒 → `issued_count` 条件自增 → 扣可用积分；同一事务，任一步失败整单回滚（券不发出、库存自增回退、积分不动）。
- **与领券中心共享额度**：`mkt_user_coupon` 唯一键 `uk_user_coupon(user_id, coupon_id)` 兜底「每人每券 1 张」，领过的不能兑、兑过的不能领；`source` 1 领取 / 2 兑换、`exchange_points` 记兑换花费（领取为 0），`GET /api/coupons/mine` 行输出这两个字段。
- **积分**：`PointService.consume` 条件 `points >= p AND points - locked_points >= p`（不侵占下单冻结），写 `ums_point_log(type=7)`「积分兑换」；券用掉或过期都不退分。
- **校验**：`所需积分需在 1–100000 之间`、`排序需在 0–9999 之间`、`请选择要兑换的优惠券`、`该券已配置兑换`；兑换失败 `兑换活动不存在` / `兑换活动已关闭` / `优惠券已停止发放` / `该优惠券已领取` / `优惠券已领完` / `积分不足，还差 N 分` / `请先登录会员后再兑换`。

## 多店铺 / 多租户（M39）

一套部署多家店：所有业务数据按 `tenant_id` 隔离，`id = 0` 是平台自营（`code = plat`）。店铺编码是登录凭据与数据归属标识，创建后不可修改。

| 方法 | 路径 | 鉴权 | 说明 |
|------|------|------|------|
| POST | /api/auth/login | 公开 | 请求体加可选 `tenantCode`（空或 `plat` 按平台自营，大小写不敏感）；响应加 `tenant {id, code, name}`；店铺不存在或停用统一报「店铺不存在或已停用」 |
| POST | /api/member/auth/login、/api/member/auth/register | 公开 | 同上加可选 `tenantCode`；手机号按 `(phone, tenant_id)` 唯一，同号可在不同店各注册一次 |
| GET | /api/admin/tenants | 平台超管 | 列表，`keyword`（≤32 字，模糊匹配编码与名称）、`status`（1/0，其他值报「状态只能是 0 或 1」）、`expiring`（`true` 只出「未过期且剩余 ≤ 阈值」，阈值 `yichen.mall.tenant.expiring-days` 默认 30、`<=0` 关闭；其余值不过滤）；按 id 升序、平台自营固定第一行；每项含 `platform / initialized / expired / expireDaysLeft / expiringSoon`（长期店 `expireDaysLeft = null`，已过期 `0`，其余向上取整到天） |
| POST | /api/admin/tenants | 平台超管 | 新建：`{code, name, contact?, phone?, expireAt?, remark?, adminUsername?, adminPassword?}`；编码转小写且全表唯一（重复报「店铺编码已存在」）；同时建该店管理员账号（缺省 `admin` / `yichen123`），`sys_user` 唯一键为 `(username, tenant_id)` |
| PUT | /api/admin/tenants/{id} | 平台超管 | 编辑资料：`{name, contact?, phone?, expireAt?, remark?}`；编码不可改；`expireAt` 必须 ISO 带 T（`2027-12-31T23:59:59`），传空即清空（回到长期），联系人/电话/备注同理；续期请用 `/renew` 而不是直接改这里 |
| PUT | /api/admin/tenants/{id}/status | 平台超管 | 启停：`{status}` 只收 0/1；平台自营不可停用（「平台自营店铺不可停用」）；与现值相同视为幂等成功；停用不撤已签发令牌 |
| POST | /api/admin/tenants/{id}/renew | 平台超管 | 续期：`{days(1~3650), enable?}`；起算 `max(now, 原到期)`（提前续期不抹掉剩余时间、已过期从现在起算），续期后到期时间不得超「现在 + 3650 天」；`enable` 默认 `false`（只延长到期时间、不改 status）；平台自营报「平台自营店铺长期有效，无需续期」 |
| POST | /api/admin/tenants/{id}/bootstrap | 平台超管 | 幂等初始化 7 类主数据（分类 3 / 运费 1 / 等级 4 / 签到 1 / 评价奖励 1 / 售后原因 10 / 满减 1 默认停用），返回 `{tenantId, created:{类别:条数}, skipped:[类别]}`；店铺已停用报「店铺已停用，请先启用再初始化」 |
| GET | /api/mall/tenant | 公开 | 按 `code` 查店铺 `{code, name, platform}`；不传按 plat；不存在、停用或**已过到期时间**统一报 400「店铺不存在或已停用」；不下发到期时间等运营字段 |
| GET | /api/mall/tenants | 公开 | 买家选店列表：只出启用店，字段只有 `{code, name, platform}`，平台自营在首位（H5 选店弹层用） |

- **权限**：上述 `/api/admin/tenants/**` 只对令牌 `tid = 0` 开放，子店管理员一律 403「仅平台超管可管理店铺」（`TenantService.requirePlatformAdmin()`）。
- **到期即视为停用（M42）**：`TenantDirectory.active(now)` 是唯一判据（`status == 1 && (expireAt == null || expireAt > now)`），登录、`X-Tenant-Code` 选店、公开店铺列表/详情全部按它现算，**到期当刻即拒绝**，不等缓存过期也不等任务；`TenantExpireTask`（默认 10 分钟）只是把 `status` 写成 0，让管理端看到的事实与真实一致。
- **初始化不播种**商品、优惠券、轮播图；`initialized` 以 `mkt_freight_rule` 是否存在判定（bootstrap 必建运费规则）。
- **定时任务**（订单超时关闭、自动确认收货）逐启用租户执行，不再只跑平台自营。

### 买家侧选店请求头（M40）

- 所有 `/api/mall/**` 公开接口支持可选请求头 **`X-Tenant-Code: <店铺编码>`**：**没有可用令牌时**决定本次请求的租户；带令牌时一律忽略（令牌 `tid` 优先）。`plat` 与不传等价，大小写不敏感
- 店铺不存在/已停用统一返回业务码 400「店铺不存在或已停用」；H5 捕获这句话即清本地选择并重弹选店
- 购物车（`/api/cart/**`）的存储已按租户隔离：`yichen:cart:{tenantId}:{userId}`。H5 换店时用同一 `clientId` 重新 `POST /api/mall/guest`（带新店铺头）拿到新租户的游客令牌即可

## 店铺结算（/api/admin/settlements，M51）

按区间把已付款订单与已完成退款聚成一张**快照单**，生成后只能确认或作废，不能改数。金额与看板共用同一套聚合，同一区间的 `netGmv` 与看板净 GMV 必然相等。

| 方法 | 路径 | 鉴权 | 说明 |
|------|------|------|------|
| GET | /api/admin/settlements | ADMIN | 列表：`status`（0 待确认 / 1 已确认 / 2 已作废）/ `from` / `to`（按 `period_start` 过滤）/ `pageNo` / `pageSize`（≤100，默认 20），返回 `{total, records[]}`，区间倒序 |
| POST | /api/admin/settlements | ADMIN | 生成：`{periodStart, periodEnd, remark?}`（`yyyy-MM-dd`），返回新单详情；区间按 `[periodStart 00:00, periodEnd 00:00)` 聚合 |
| GET | /api/admin/settlements/{id} | ADMIN | 详情（本租户内，跨租户取不到即 404 语义） |
| PUT | /api/admin/settlements/{id}/confirm | ADMIN | 确认：`0 → 1`，记 `settledBy` / `settledAt` |
| PUT | /api/admin/settlements/{id}/void?remark= | ADMIN | 作废：`0 → 2`，`remark` 选填 ≤200 字，落 `remark` 留痕 |

- **表结构（V34 `mkt_settlement`）**：`settle_no` / `period_start` / `period_end` / `order_count` / `gmv` / `refund_count` / `refund_amount` / `net_gmv` / `commission_rate` / `commission_amount` / `settle_amount` / `status` / `settled_by` / `settled_at` / `remark`；索引 `idx_settlement_period(tenant_id, period_start)`、`idx_settlement_status(tenant_id, status)`；**不建唯一键**。
- **金额口径**：`gmv = SUM(pay_amount)`（`pay_time ∈ [start, end)`）；`refundAmount = SUM(refund_amount)`（`status = 1 已完成` 且 `refund_time ∈ [start, end)`）；`netGmv = max(gmv − refundAmount, 0)`；`commission = netGmv × commissionRate`；`settleAmount = netGmv − commission`，全部 HALF_UP 两位。聚合只调 `OrderMapper.sumPayAmountBetween` / `RefundMapper.sumRefundedBetween` / `countPaidBetween` / `countRefundedBetween`。
- **佣金率**：`yichen.mall.settlement.commission-rate`（默认 `0`，即不抽佣；上限 `0.9999`，非法值一律按 0 处理），生成时快照进单，改配置不影响历史单。
- **唯一性不是键、是查询**：生成前查「同租户、`status != 2` 且区间相交」的单，命中报 `该区间与结算单 STxxxx 重叠，请先作废或调整区间`；作废后可对同区间重新生成。
- **区间校验顺序**：开始/结束非空 → 开始早于结束 → 跨度 ≤366 天 → 结束不得晚于「明天」。`partial = periodEnd > today`，为 `true` 时页面提示「区间还没走完，金额只是当下快照」（允许含今天，但之后的订单不会进这张单）。
- **单号**：`ST + yyyyMMdd(生成日) + 6 位当日序号`，共 16 位；生成后查一次占用，撞号顺延最多 5 次。
- **状态机**：`0 待确认 → 1 已确认`、`0 待确认 → 2 已作废`；`transit` 用 `WHERE status = 0` 条件更新，命中 0 行时回查现值并报「结算单已被确认/作废，请刷新后重试」。
- **边界报错**：`结算区间开始日期不能为空` / `结算区间结束日期不能为空` / `结算区间开始日期必须早于结束日期` / `结算区间最长 366 天` / `结算区间结束日期不能晚于明天` / `备注最多 200 字` / `结算单不存在`。
- **不做**：分账打款提现、发票税务、按类目或按店铺配置佣金率、跨店批量结算、逐笔挂账表、定时自动生成（结算单导出已由 M52 导出中心提供）。

## 数据导出（/api/admin/*/export，M52 / M53）

把列表页当前筛选条件下的数据导成 CSV。**这些端点都不走 `R<T>`**：成功时是二进制流（`Content-Type: text/csv;charset=UTF-8` + `Content-Disposition: attachment`，正文以 UTF-8 BOM 开头），失败时才是 `R`（HTTP 200 + JSON），前端必须靠 `Content-Type` 判定。

| 方法 | 路径 | 鉴权 | 说明 |
|------|------|------|------|
| GET | /api/admin/orders/export | ADMIN | 订单流水：`status`（0~6）/ `orderNo`（模糊）/ `from` / `to`（按下单时间，`yyyy-MM-dd`，左闭右开、单边可缺省），17 列、`id ASC` |
| GET | /api/admin/settlements/export | ADMIN | 结算单：`status`（0~2）/ `from` / `to`（按 `period_start` 过滤），15 列、`periodStart DESC, id DESC` |
| GET | /api/admin/orders/items/export | ADMIN | 订单明细（M53）：`status` / `orderNo` / `from` / `to` 与订单流水完全一致，19 列、`o.id ASC, i.id ASC` |

- **订单流水 17 列**：`orderNo,status,statusLabel,userId,totalAmount,promotionAmount,couponAmount,pointsUsed,pointsAmount,freightAmount,payAmount,refundedAmount,createdAt,payTime,shipTime,shipCompany,shipNo`
- **结算单 15 列**：`settleNo,periodStart,periodEnd,orderCount,gmv,refundCount,refundAmount,netGmv,commissionRate,commissionAmount,settleAmount,statusLabel,settledBy,settledAt,remark`
- **订单明细 19 列（M53）**：`orderNo,status,statusLabel,userId,createdAt,payTime,skuNo,spuId,spuName,skuId,skuName,quantity,skuPrice,originPrice,flashSaleName,lineAmount,refundedQuantity,orderPayAmount,orderRefundedAmount`
- **格式口径**：状态给「数字 + 中文」两列，中文只取 `OrderStatus.getLabel()`（管理端口径，`2 已发货`）与 `SettlementView.labelOf()`，不另写映射；金额 2 位 HALF_UP、佣金率 4 位、时间 `yyyy-MM-dd HH:mm:ss`、空值输出空串。
- **行数上限 5000，超限直接拒绝不截断**（截断会让人拿到半份数去对账）：探超用 `LIMIT 5001` 一次判定，先探超再取数，报 `导出结果超过 5000 行上限，请缩小时间范围或筛选条件`。
- **只查单表、不复用分页**：`PageQuery.MAX_PAGE_SIZE = 100` 取不到 5000 行，订单流水与结算单各走一条 `LambdaQueryWrapper`；不改表、不加索引、不落导出历史。明细导出必须 join（`order_item` + `order` + `pms_sku`/`pms_spu` + 退款件数派生表），wrapper 表达不了，走 `OrderItemMapper#exportItems` 的原生 `@Select`，租户条件仍由插件追加。
- **字段口径 = 页面口径**：不导手机号与收货人（管理端列表本就不下发，CSV 落盘即脱离权限）。订单明细是单列的一张报表（M53）：`skuNo`/`spuName` 取商品主数据当前值（`pms_sku`/`pms_spu` 不带 `deleted=0`，商品下线仍能读到编码），`skuName`/`skuPrice` 是下单快照，`lineAmount = skuPrice × quantity`，`refundedQuantity` 只聚合 `oms_refund.status=1`（已完成）的件数，`orderPayAmount`/`orderRefundedAmount` 每行重复便于直接透视。
- **边界报错**：`开始日期不能晚于结束日期` / `非法订单状态：9` / `非法结算状态：3` / 未登录 401。
- **文件名**：`CsvDownload.stamped(prefix)` → `orders-20261224-1801.csv` / `settlements-20261224-1801.csv` / `order-items-20261224-1830.csv`（`prefix-yyyyMMdd-HHmm.csv`）。
- **明细导出的上限单位是明细行**（5000 行）：一单多件会比订单表更早触顶，超限同样是 `LIMIT 5001` 探超后拒绝。
- **不做**：xlsx（不引 POI）、异步导出、下载中心、OSS 落盘、导出历史表、列自选、分片续传、超 5000 行流式导出、买家侧导出、跨店批量导出。

## 支付对账（/api/admin/recon，M54）

按渠道 + 账期把渠道账单与库内成功支付单逐笔比对。**只做核对，不动金额、不写 `oms_pay_record`**；只标差异，不自动补单/退款/追平。

| 方法 | 路径 | 鉴权 | 说明 |
|------|------|------|------|
| POST | /api/admin/recon/batches | ADMIN | 执行对账：`{channel, reconDate, inject?, remark?}`。`channel` 只收 `mock`/`wechat`/`alipay`（大小写归一）；`reconDate` 为 `yyyy-MM-dd`，不晚于今天；`inject` 仅 `mock` 可用（`channelOnly`/`localOnly`/`amountMismatch` 逗号分隔） |
| POST | /api/admin/recon/batches/import | ADMIN | 导入渠道账单（multipart `file`），query 带 `channel` / `reconDate` / `remark`；表头必须含 `outTradeNo,channelTradeNo,amount,paidAt`，≤2MB、≤5000 行 |
| GET | /api/admin/recon/batches | ADMIN | 列表：`status`(0/1/2/9) / `channel` / `from` / `to`（按 `recon_date`） / `pageNo` / `pageSize`（≤100），`recon_date DESC, id DESC` |
| GET | /api/admin/recon/batches/{id} | ADMIN | 详情：批次汇总 + 三类差异计数 + 状态文案 |
| GET | /api/admin/recon/batches/{id}/diffs | ADMIN | 差异分页：`status`(0/1/2) / `diffType`(1/2/3) 可选 |
| POST | /api/admin/recon/diffs/{id}/handle | ADMIN | 处理差异：`{status: 1 已处理 / 2 已忽略, remark?}`，只接受 `0 待处理` 的行 |
| POST | /api/admin/recon/batches/{id}/void | ADMIN | 作废批次：`{remark?}`，只改状态、不动差异行 |
| GET | /api/admin/recon/batches/{id}/export | ADMIN | 导出差异 CSV（不走 `R<T>`）：11 列、`recon-diffs-yyyyMMdd-HHmm.csv`、带 UTF-8 BOM |

- **表结构（V35）**：`oms_recon_batch`（`recon_no` / `channel` / `recon_date` / `status` / `local_count` / `local_amount` / `channel_count` / `channel_amount` / `matched_count` / `diff_count` / `diff_amount` / `source`(1 模拟 2 导入) / `operator` / `remark` / `voided_by` / `voided_at`，索引 `idx_recon_date` / `idx_recon_channel` / `idx_recon_status`）；`oms_recon_diff`（`batch_id` / `diff_type` / `pay_id` / `pay_no` / `order_no` / `channel_trade_no` / `local_amount` / `channel_amount` / `diff_amount` / `status`(0 待处理 1 已处理 2 已忽略) / `remark` / `handled_by` / `handled_at`，索引 `idx_recon_diff_batch` / `idx_recon_diff_type`）。**均不建带 `deleted` 的唯一键**。
- **账期口径**：`oms_pay_record.pay_time ∈ [reconDate 00:00, 次日 00:00)`，与看板 GMV、结算单同口径；只取 `status = 1`（成功）的支付单，对支付单**只读零 UPDATE**。
- **唯一性不是键、是查询**：同渠道同账期只能有一份 `status != 9` 的批次，命中报 `该渠道该账期已有一份非作废对账批次（xxx），请先作废`；作废后可重跑同账期。
- **三类差异**：`1 渠道独有`（渠道有、库内无，`local_amount = 0`）、`2 库内独有`（库内有、渠道无，`channel_amount = 0`）、`3 金额不符`（同商户单号两边都有但金额不同）。`diff_amount = channel_amount − local_amount` 带符号；批次级 `diff_amount` 是差异行绝对值之和（不是净额，净额会一正一负抵掉）。
- **不变量 `matched + diffCount = 并集`，`并集 = local + channel − 两边都有的商户单号数`**：扣的是交集，不是 matched——金额不符的单号两边都有却不属于 matched（它进 diff）。README/设计文档/`compare` javadoc/单测断言四处必须一致。
- **批次是快照**：执行后笔数与金额固化，后续新支付单不会自动刷新；要新数据就作废重跑。
- **边界报错**：`不支持的支付渠道：xxx` / `对账账期不能晚于今天` / `对该账期不能导入账单` / `对账单表头必须包含 outTradeNo, channelTradeNo, amount, paidAt` / `对账单不能为空` / `对账单最多 5000 行` / `对账单不能超过 2MB` / `备注不能超过 200 字` / `该差异已处理或已忽略，请刷新` / 未登录 401。
- **`page()` 的坑**：MP 条件式 `eq(condition, col, normalizeChannel(channel))` 会**无条件求值**第三个参数，`channel = null` 时直接抛「支付渠道不能为空」。必须先算 `channelFilter`（空则 null）再 `eq(channelFilter != null, ...)`。
- **不做**：真实渠道账单下载（`wechat`/`alipay` 未配置时直接报业务错误）、自动补单/自动退款/差异自动追平、手续费与费率核对、定时自动对账、结果推送、历史归档、多币种、对账反写 `oms_pay_record`。

## 供应商主数据（/api/admin/suppliers，M57）

补货链路的「向谁买」。一家供应商一行，**只启停不删除**；一个 SKU 只挂一个主供应商（`pms_sku.supplier_id` 可空）。

| 方法 | 路径 | 鉴权 | 说明 |
|------|------|------|------|
| GET | /api/admin/suppliers | ADMIN | 列表：`keyword`（编码 / 名称 / 联系人）、`status`(0/1)、`pageNo`、`pageSize`（≤100），`id ASC`；每行带 `skuCount`（聚合 `pms_sku` 在用数） |
| POST | /api/admin/suppliers | ADMIN | 新建：`{code?, name(2~64), contact?(≤32), phone?(`^[0-9+\- ]{5,20}$`), address?(≤256), remark?(≤200)}`；`code` 留空按 id 生成 `SUP{id:04d}` |
| PUT | /api/admin/suppliers/{id} | ADMIN | 编辑：同字段但**没有 `code`**（创建后不可改码）；可空字段传 `null` 能清空 |
| PUT | /api/admin/suppliers/{id}/status | ADMIN | 启停：`{enabled: 0|1}`，不存在报「供应商不存在，请刷新后重试」 |

- **表结构（V38）**：`pms_supplier`（`code` / `name` / `contact` / `phone` / `address` / `status`(1 启用 0 停用) / `remark` / `tenant_id` / 时间戳 / `deleted`，索引 `idx_supplier_code` / `idx_supplier_name` / `idx_supplier_status`）。**不建带 `deleted` 的唯一键**，编码与名称唯一性由服务层现查。种子 3 家：`SUP0001 华东数码供应链` / `SUP0002 深圳优选电子` / `SUP0003 云栖自营仓`。
- **编码规则（`SupplierNoService` 唯一实现）**：手填需 `^[A-Z0-9][A-Z0-9_-]{1,31}$`、统一转大写；**不得占用 `SUP+数字` 自动号段**（`SUP001` 也算，防止「看着像自动码实为手填」）；自动码「先插后回写」（插入后按 id 条件 UPDATE `SUP{id:04d}`，0 行回查兜底）。
- **SKU 挂供应商走商品编辑**：`POST/PUT /api/admin/spus` 的 `skus[].supplierId` 是**三态**——字段缺省 = 不动、`0` = 清空、正数 = 设置（进服务后 `require()` 校验存在性，不存在报「供应商不存在，请刷新后重试」并整单回滚）；`PUT` 侧 `@Min(0)` 拦负数。清空必须走 `LambdaUpdateWrapper.set()`（`updateById` 会跳过 null）。商品详情 `skus[]` 下发 `supplierId` / `supplierName`（一次 `IN` 补齐，不逐行查）。
- **补货拆单**：`POST /api/admin/replenish/orders` 按 `supplier_id` 分组落单（升序、未指定最后）；返回体见下一节的 `orderCount` / `orders[]` / `splitHint`。
- **不做**：删除供应商、批量导入导出、供应商结算与对账、一 SKU 多供应商与报价比价。
- **边界报错**：`供应商编码已存在：X` / `供应商名称已存在：X` / `供应商编码不能占用自动号段（SUP+数字）` / `供应商编码需以字母或数字开头，且只含字母、数字、下划线、中划线` / `供应商不存在，请刷新后重试` / 未登录 401。

## 库存预警与补货建议（/api/admin/replenish，M55）

答「该补多少货」。规则是每个 SKU 一条（安全库存 / 覆盖天数 / 起订量），建议量按销售窗口实时算；**补货单只是意图，不改库存**。

| 方法 | 路径 | 鉴权 | 说明 |
|------|------|------|------|
| GET | /api/admin/replenish/rules | ADMIN | 规则列表：`keyword`（SKU 编码 / SKU 名称 / 商品名）、`pageNo`、`pageSize`（≤100） |
| POST | /api/admin/replenish/rules | ADMIN | 批量保存（按 `skuId` upsert，1~50 条）；同一 SKU 只留一条 |
| PUT | /api/admin/replenish/rules/{id} | ADMIN | 改单条（`safetyStock`/`coverDays`/`minOrderQty`/`inspectRequired`/`enabled`/`remark`） |
| PUT | /api/admin/replenish/rules/{id}/status | ADMIN | 启停：`{enabled: 0|1}` |
| GET | /api/admin/replenish/preview | ADMIN | 实时预览（不落库）：`salesDays`(1~90，缺省 30) / `coverDays`(传值则覆盖各 SKU 规则，试算用) / `keyword`（匹配 SKU 编码 / SKU 名称 / 商品名） / `onlyLow`；每行带 `inspectRequired`（M58）与 `costPrice / amount`（M61，缺价时两者都是 `null`），单头带 `totalAmount`（有一行缺价即 `null`）与 `missingCostCount`（只统计 `qty>0` 的行） |
| POST | /api/admin/replenish/orders | ADMIN | 生成补货单：`{skuIds[]（去重后 1~200）, salesDays?, remark?}`，服务端重算，不缺货的不写明细；**按 `supplier_id` 自动拆单**，返回 `{orderId, replenishNo, created, totalQty, orderCount, splitHint, orders[], skipped[]}`（单张时顶层回填 `orderId/replenishNo`，多张时这两个为 null；`created` 恒为明细总行数） |
| GET | /api/admin/replenish/orders | ADMIN | 列表：`status`(0 待下单 / 1 已下单 / 2 已取消 / 3 部分到货 / 4 已到货) / `from` / `to`（创建日期，`to` 含当天）/ `pageNo` / `pageSize`，`created_at DESC, id DESC`；每行带 `arrivedQty/remainQty/receivedQty/rejectedQty/receivedAt` |
| GET | /api/admin/replenish/orders/{id} | ADMIN | 详情：单头（带 `totalAmount` 快照与现算的 `missingCostCount`，M61）+ 明细快照（按 SKU 升序，每行带 `arrivedQty/remainQty/receivedQty/rejectedQty/inspectRequired` + `costPrice / amount`）+ `receipts[]`（到货记录，倒序最多 20 条，单头与逐行带 `receivedAmount / rejectedAmount`，M61） |
| PUT | /api/admin/replenish/orders/{id}/markOrdered | ADMIN | 标记已下单：0 → 1，记 `orderedBy/orderedAt`，可顺带改 `remark` |
| PUT | /api/admin/replenish/orders/{id}/cancel | ADMIN | 取消：仅 0 → 2（已下单 / 已到货不能取消） |
| GET | /api/admin/replenish/orders/{id}/export | ADMIN | 导出明细 CSV（不走 `R<T>`）：10 列、`replenish-{单号}.csv`、带 UTF-8 BOM |
| POST | /api/admin/replenish/orders/{id}/receipts | ADMIN | 登记到货（M56 / M58 / M61）：`{items:[{orderItemId, arrivedQty(1~99999), qualifiedQty?, concededQty?, rejectedQty?}], remark?(≤200)}`，`items` 1~200 行、同单内 `orderItemId` 不得重复；仅状态 1/3 可登记；超收 / 行不属于本单 / SKU 已删除整单拒绝；**需检 SKU 必填三数且 `合格+让步+拒收 == arrivedQty`，免检 SKU 传三数直接报错**；入库只加合格 + 让步，拒收只留痕；返回 `{receiptId, receiptNo, arrivedQty, receivedQty, rejectedQty, receivedAmount, order, items[]}`（`receivedAmount` 按**快照价**算，缺价行与缺价单头为 `null`） |
| GET | /api/admin/replenish/orders/{id}/receipts | ADMIN | 到货记录：倒序、最多 20 条，每条含 `receiptNo/arrivedQty/remark/createdBy/createdAt` 与明细行 `skuNo/skuName/arrivedQty/qualifiedQty/concededQty/rejectedQty/conclusion/conclusionLabel`（M58） |

- **表结构（V36）**：`pms_replenish_rule`（`sku_id` / `safety_stock` / `cover_days` / `min_order_qty` / `enabled` / `remark`）；`pms_replenish_order`（`replenish_no`(`RP` + `yyyyMMdd` + 6 位) / `item_count` / `total_qty` / `status`(0/1/2，V37 扩到 0~4) / `sales_days` / `created_by` / `ordered_by` / `ordered_at` / `remark`）；`pms_replenish_order_item`（`replenish_id` / `sku_id` / `sku_no` / `sku_name` / `spu_name` / `available_stock` / `daily_sales` / `cover_days` / `safety_stock` / `min_order_qty` / `suggest_qty`）。**均不建带 `deleted` 的唯一键**，「同 SKU 同时只允许一张待下单」由服务现查。
- **到货回填（V37，M56）**：`pms_replenish_order` 加 `arrived_qty`（默认 0）/ `received_at`（首次全部到齐写一次、之后不刷），`pms_replenish_order_item` 加 `arrived_qty`；新表 `pms_replenish_receipt`（`receipt_no`(`RR` + `yyyyMMdd` + 6 位) / `order_id` / `replenish_no` / `arrived_qty` / `remark` / `created_by` / `created_at`）与 `pms_replenish_receipt_item`（`receipt_id` / `order_item_id` / `sku_id` / `sku_no` / `sku_name` / `arrived_qty`）。状态机 `0 待下单 → 1 已下单 → 3 部分到货 → 4 已到货`、`0 → 2 已取消`；到货入库只走 `SkuStockService.receive`（加库存 + `StockLogType.PURCHASE_IN(8)` 流水，`order_no` 记补货单号、`remark` 记到货单号），错数不改到货单、走批量调库存留「人工调整(4)」流水。
- **到货质检（V39，M58，只加列不建表）**：`pms_replenish_rule.inspect_required`（默认 0 免检）；`pms_replenish_receipt_item` 加 `qualified_qty / conceded_qty / rejected_qty`；`pms_replenish_order_item` 与 `pms_replenish_order` 各加 `received_qty / rejected_qty`；历史数据回填为「全部合格」。硬不变量 `arrived_qty = received_qty + rejected_qty`，库存只加 `received_qty`，拆分快照只在到货明细里（单表明细不落三数）。
- **金额（V42，M61）**：`pms_sku.cost_price DECIMAL(10,2)`（可空 = 未维护）、`pms_replenish_order_item.cost_price`（下单快照）、`pms_replenish_order.total_amount`（算不全为 NULL）；`missingCostCount` 不落列、按明细现算（只数 `qty>0` 且缺价的行）。
- **算法只有一份**（`ReplenishService.suggestQty`，package-private static）：`dailySales = 窗口内已付款件数 ÷ salesDays`（2 位 HALF_UP，窗口 `pay_time ∈ [now − salesDays, now)`，只看 `pay_time` 非空）→ `target = ceil(dailySales × coverDays) + safetyStock` → `raw = target − (stock − locked_stock)`，`raw <= 0` 返回 0 → `ceil(raw / minOrderQty) × minOrderQty`。**预览与生成共用这一段代码**，前端传的数值不被采信。
- **不变量**：`suggest_qty` 恒为 `min_order_qty` 的整数倍且 > 0；拆单分组顺序固定 `supplier_id ASC` 且未指定供应商排最后（同组内按 `sku_id` 升序），**「同 SKU 只允许一张待下单」按 SKU 判定、与供应商无关**，供应商停用不阻断补货（预览给 `supplierInactive`、单头仍写名字快照）；停用规则、停用 SKU、已删除 SKU 不出建议；同 SKU 已有待下单补货单时再次勾选进 `skipped`（原因「已有待下单的补货单」）；补货单任何状态都**不改 `pms_sku.stock`、不写 `pms_stock_log`**。
- **`skipped` 有原因才可解释**：`SKU 不存在` / `未配置补货参数` / `已有待下单的补货单` / `库存充足，无需补货`；`created = 0` 时不落单。
- **未配规则的看板口径**：`preview.noRuleLowCount` = 未配置启用规则、且可售 ≤ 低库存阈值（沿用 `yichen.mall.dashboard.low-stock-threshold`，默认 10）的 SKU 数，用来提示「这些货你还没设规则」。
- **边界报错**：`销售窗口必须在 1~90 天之间` / `覆盖天数必须在 1~90 天之间` / `安全库存不能为负数` / `起订量至少 1` / `一次最多保存 50 条补货参数` / `一次最多选择 200 个 SKU` / `开始日期不能晚于结束日期` / `补货单不存在` / `重复标记已下单，请刷新` / `已下单的补货单不能取消` / 未登录 401。
- **不做**：自动采购单与供应商闭环、多仓与在途库存、销量预测模型、安全库存自动调参、定时自动出建议、预警消息推送、反向改 `stock`。

## 采购退货（/api/admin/purchase-returns，M59）

拒收件退供应商：**纯单据流**——不动 `pms_sku.stock`、不写 `pms_stock_log`、不改补货单状态（拒收件在 M58 就从没入库）。

| 方法 | 路径 | 权限 | 说明 |
| --- | --- | --- | --- |
| GET | /api/admin/purchase-returns | ADMIN | 列表：`status`(0 待退货 / 1 已退货 / 2 已取消) / `orderId` / `supplierId` / `keyword`(退货单号或补货单号，≤32 字) / `from` / `to`（创建日期，`to` 含当天）/ `pageNo` / `pageSize`(≤100)，`id DESC`；每行带 `itemCount` |
| GET | /api/admin/purchase-returns/{id} | ADMIN | 详情：`{order, items[]}`，明细带 `receiptNo / orderItemId / skuNo / skuName / rejectedQty(该批拒收快照) / returnQty` |
| GET | /api/admin/purchase-returns/returnable?orderId= | ADMIN | 可退清单：按到货明细行出 `{receiptItemId, receiptId, receiptNo, receiptCreatedAt, orderItemId, skuId, skuNo, skuName, rejectedQty, returnedQty, returnableQty}`，**只出 `returnableQty > 0` 的行** |
| POST | /api/admin/purchase-returns | ADMIN | 建单：`{orderId, reason(必填 ≤100), remark?(≤255), items:[{receiptItemId, returnQty(1~99999)}]}`，`items` 1~50 行且同一到货行只能填一次；每行件数不得超该批可退（并发由条件 UPDATE 守）；返回 `{id, returnNo, totalQty, status, statusLabel}` |
| POST | /api/admin/purchase-returns/{id}/confirm | ADMIN | 确认已退：0 → 1，写 `finishedBy/finishedAt`；重复确认幂等返回当前单 |
| POST | /api/admin/purchase-returns/{id}/cancel | ADMIN | 取消：仅 0 → 2，写 `canceledBy/canceledAt` 并把已退件数释放回可退额度；重复取消幂等；已退货不可取消 |

- **额度锚在到货明细行**：`可退 = 拒收 − 已退`，`pms_replenish_receipt_item.returned_qty` 是额度占用的唯一计数列（同一补货明细可分多批到货，每批拒收是不同货，所以不能按补货明细行算）。
- **占额度与释放都走条件 UPDATE**：建单逐行 `addReturned`（`rejected_qty - returned_qty >= qty`，0 行报「可退 N 件，建单失败，请刷新后重试」），取消逐行 `releaseReturned`（`returned_qty >= qty`）。
- **单号** `PT + yyyyMMdd + 6 位`（当日 `selectCount(likeRight)+1` 起、撞号顺延 5 次）。
- **表结构（V40）**：`pms_purchase_return`（`return_no` / `order_id` / `replenish_no` / `supplier_id` / `supplier_name` / `status` / `total_qty` / `reason` / `remark` / `created_by` / `finished_by` / `finished_at` / `canceled_by` / `canceled_at`）；`pms_purchase_return_item`（`return_id` / `receipt_item_id` / `receipt_id` / `receipt_no` / `order_item_id` / `sku_id` / `sku_no` / `sku_name` / `rejected_qty` / `return_qty`）；`pms_replenish_receipt_item` 加 `returned_qty`。**均不建带 `deleted` 的唯一键**。
- **边界报错**：`退货单不存在：{id}` / `补货单不存在：{id}` / `到货行不存在：{id}` / `{skuNo} 不属于补货单 {replenishNo}` / `{skuNo} 可退 N 件，本次填了 M 件，请刷新后重试` / `退货原因必填` / `退货原因最多 100 字` / `备注最多 255 字` / `同一到货行只能填一次：{id}` / `至少要退一行` / `一张单最多 50 行` / `退货件数至少 1 件` / `只有「待退货」的退货单可以确认，当前状态：{label}` / `只有「待退货」的退货单可以取消，当前状态：{label}` / `关键词最多 32 字` / `开始日期不能晚于结束日期` / 未登录 401。
- **不做**：让步或合格品退货、退款/应付冲减/红字发票/结算冲抵、退货运单号与物流轨迹、供应商确认回执、退货超时提醒、退货原因字典、自动建单。

## 供应商对账（/api/admin/supplier-reconcile，M60）

**纯读、零建表零加列**，只补 `V41` 一条索引。五数全来自既有列，**不 join 退货单**（否则成了第二套口径，还会把已取消的退货单算进来）。

| 方法 | 路径 | 权限 | 说明 |
| --- | --- | --- | --- |
| GET | /api/admin/supplier-reconcile/summary | ADMIN | 汇总：`from` / `to`（`yyyy-MM-dd` 严格 ISO，必填）/ `supplierId`（**0 = 未指定供应商**）/ `keyword`(≤32 字，匹配供应商编码与名称)；返回 `{from, to, totals{8 数 + 3 金额 + missingCostCount}, rows[]}`，每行 8 数 + 3 金额（`receivedAmount/rejectedAmount/returnedAmount`，M61）+ `missingCostCount` + `supplierId / supplierCode / supplierName / unspecified` |
| GET | /api/admin/supplier-reconcile/detail | ADMIN | 明细：同筛选 + `skuNo`（归一为大写去空白）+ `pageNo` / `pageSize`(≤100)；`PageResult`，每行带 `receiptNo / receiptCreatedAt / replenishNo / orderNo? / supplierId / supplierName / skuId / skuNo / skuName / arrivedQty / receivedQty / rejectedQty / returnedQty / pendingReturnQty` + `unitPrice / receivedAmount / rejectedAmount / returnedAmount`（M61，缺价全为 `null`） |
| GET | /api/admin/supplier-reconcile/export | ADMIN | 导出 CSV **15** 列 `supplierCode,supplierName,from,to,arrivedQty,receivedQty,rejectedQty,returnedQty,pendingReturnQty,receivedAmount,rejectedAmount,returnedAmount,receiptCount,orderCount,skuCount`（`text/csv;charset=UTF-8` + BOM，**不走 `R<T>`**），文件名 `supplier-reconcile-yyyyMMdd-HHmm.csv`；明细超 20000 行直接拒绝；**缺价单元格写空串，不写 `0.00`** |

- **口径（5 数 + 3 计 + 3 金额）**：到货 `arrived_qty`、入库 `qualified_qty + conceded_qty`（M58 只加合格 + 让步）、拒收 `rejected_qty`、已退 `returned_qty`、待退 `max(rejected − returned, 0)` 现算；`receiptCount`（到货批次数）、`orderCount`（涉及补货单数）、`skuCount`（`COUNT(DISTINCT sku_id)`）**只出现在区间汇总行，明细行不带**；金额（M61）：入库 `SUM(合格 + 让步) × 快照价`、拒收 `SUM(拒收件 × 快照价)`、退货 `SUM(已退件 × 快照价)`，聚合用 `SUM(CASE WHEN cost_price IS NOT NULL THEN qty*cost_price)` —— **部分有价就是有价部分之和，全缺价才 `null`**，缺价行数另由 `missingCostCount` 计（SQL 里 `SUM(CASE WHEN cost_price IS NULL THEN 1 ELSE 0 END)` 现算，**不落列**）。
- **时间锚点 = 到货时间**：`pms_replenish_receipt.created_at ∈ [from 00:00, to+1 00:00)`，退货确认时间不参与归集（按退货时间算是第二口径，本版不做）。
- **「已退」含已建单未确认的占用**（M59 建单即占 `returned_qty`），所以 `已退 + 待退 = 拒收` 恒成立；待退是**查询时刻的实时余额**，不是期末快照。
- **「未指定供应商」是一等分组**：`supplier_id` 为空的 SKU 汇总成一行（名称「未指定供应商」、`unspecified=true`、CSV `supplierCode` 留空），**恒定排最后、计入合计**；`supplierId=0` 是它的查询过滤值（0 不是合法 id 所以不冲突）。
- **排序**：未指定最后 → `rejectedQty desc` → `arrivedQty desc` → `supplierId asc`；**合计由供应商行 Java 累加**（不写第二条 SQL），所以「合计 = 行求和」恒成立。
- **边界报错**：`开始日期不能晚于结束日期` / `统计区间最多 366 天` / `日期格式不正确` / `关键词最多 32 字` / `供应商不存在：{id}` / `明细超过 20000 行，请缩小统计区间后再导出` / 未登录 401。
- **表结构（V41）**：只给 `pms_replenish_receipt` 加 `idx_receipt_created(tenant_id, created_at)`（窗口查询原索引会全表扫）；供应商过滤复用 M57 的 `idx_replenish_order_supplier`。
- **不做**：对账单定稿锁定与盖章 PDF 回签、月结快照表、在途统计、供应商质量评分与趋势图、按退货时间的第二口径、跨租户汇总（金额已由 M61 补齐）。

## 采购价与应付金额（/api/admin/skus/{id}/cost-price，M61）

给 SKU 补成本价，补货单生成时**快照**进明细；采购金额 = 件数 × 快照价，**应付金额 = 入库金额**（拒收件从未入库、退货退的也是拒收件，故退货不冲减应付）。

| 方法 | 路径 | 权限 | 说明 |
| --- | --- | --- | --- |
| PUT | /api/admin/skus/{id}/cost-price | ADMIN | 设置成本价：`{costPrice}`，`null` 与 `0` 同义**清空**、正数设置；返回 `{skuId, skuNo, skuName, costPrice}` |

- **校验只有一份**（`SkuCostService.normalize`，包内可见 static，商品编辑复用）：`> 0`、**超两位小数直接拒绝不四舍五入**、`≤ 99999999.99`；`@Update` 必须写 `#{costPrice,jdbcType=DECIMAL}`，否则 null 清空被 MyBatis 跳过。
- **金额的唯一算式**：`PurchaseAmounts`（`amountOf` / `totalOf`，`MONEY_SCALE=2`），补货预览行（`costPrice / amount` + 单头 `totalAmount / missingCostCount`）、补货单列表与详情、到货记录（`unitPrice / receivedAmount / rejectedAmount`）都走它；**对账聚合才下推 SQL**（整数 × 2 位小数仍 2 位、与 Java 数学等价，论证在 `SupplierReconcileQueryMapper` 类注释）。
- **空 ≠ 0**：缺价行 `costPrice` / `amount` / `receivedAmount` 全为 `null`（页面 `—`、CSV 空串）；**一行缺价则单头 `total_amount` 落 `NULL`** 并下发 `missingCostCount`（不落列、`countMissingCost(orderIds)` 一次 IN 现算，只统计 `qty>0` 的行）。
- **金额是快照**：改 SKU 成本价不回刷历史单，**到货金额也按快照价算**（同 M31 `origin_price`、M57 `supplier_name`）。
- **到货只把 `qualified + conceded` 计入入库金额**，拒收金额单列；免检行按本次到货；缺价行照常计入件数、金额为 `null`。
- **边界报错**：`成本价必须大于 0` / `成本价最多两位小数：{原值}` / `成本价不能超过 99999999.99` / `SKU 不存在：{id}` / `设置成本价失败，请重试` / 未登录 401。
- **表结构（V42）**：`pms_sku.cost_price DECIMAL(10,2)`（可空 = 未维护）、`pms_replenish_order_item.cost_price DECIMAL(10,2)`（下单快照）、`pms_replenish_order.total_amount DECIMAL(14,2)`（算不全为 NULL）。
- **不做**：应付台账 / 付款单 / 预付款核销 / 账期提醒、发票与税率 / 币种、采购价历史与调价流水、比价与多供应商报价、成本结转与毛利、批量改成本价 CSV、金额筛选与排序、到货层落金额列。

## 订单状态机

```
待支付(0) → 已支付(1) → 已发货(2) → 已完成(3)
待支付(0) → 已取消(4)（用户取消 / 超时自动关闭，默认 30 分钟轮询）
已支付(1) / 已发货(2) / 已完成(3) → 退款中(5)（售后申请覆盖订单剩余全部件数时）
退款中(5) → 已退款(6)（仅退款同意；或退货退款确认收货后退款到账）
退款中(5) → 申请前状态（商家拒绝 / 买家撤销，目标取自退款单 order_status_before）
```

「退款中 → 申请前状态」是唯一的回退流转，回退目标不接受外部传入，只认退款单里记录的 `order_status_before`。

售后 v2 起，**部分退款不再改订单状态**：只退一件时订单保持原状态，仅当本次申请覆盖订单剩余全部件数（或额度累加已等于实付）才进 `5 退款中`；额度用 `oms_order.refunded_amount` 条件累加占用，拒绝/撤销时释放。同一订单同时只允许一张进行中售后单（状态 0/4/5/6）。换货完成后该件计入已售后数量（可售后件数 = 订单件数 − 已退款 − 已换货完成），不能再退、再换。

售后期限（M13）：只有「已完成」订单受限，截止时间 = `finish_time + N 天`（默认 15，含截止当天）；已支付/已发货属于在途，不设限；`finish_time` 为空的历史数据放行。窗口天数由 `yichen.mall.after-sale.window-days`（环境变量 `AFTER_SALE_WINDOW_DAYS`）配置，`<=0` 表示不限制。超期申请（整单与按明细一致）返回业务错误「已超过售后期限（确认收货后 N 天），如有疑问请联系客服」，已提交的售后单不受影响。

所有流转接口以条件更新落库（`WHERE status = 原状态`）。若扫描到状态后、落库前已被其它请求改变（如支付成功与超时关单并发），接口返回业务错误「订单状态已变更，请刷新后重试」，且不会重复回补库存。

## 库存模型（pms_sku）

- `stock`：可用库存；`locked_stock`：锁定库存
- 每次库存变动都落一条 `pms_stock_log`（`change_type` 1 锁定 / 2 支付扣减 / 3 取消回补 / 4 盘点调整 / 5 退款回补 / 6 换货回补 / 7 换货补发），记变更量与变更后余量快照；流水写失败只 warn，不阻断库存主流程
- `pms_spu.sold_count`：销量口径是**已付款件数**（支付确认时按 SPU 聚合累加），取消与超时不回退；商品列表与详情直接返回 `soldCount`
- 下单：`stock -= n, locked_stock += n`（原子条件更新，可用不足则失败）
- 支付：`locked_stock -= n`；取消/超时：`stock += n, locked_stock -= n`
- 退款成功：`stock += n`（锁定库存在支付时已释放，不动 `locked_stock`），销量不回退；`n` 取该售后单明细的件数合计（v0.4 无明细的老单据回退为整单全量回补）
- 换货：商家收货 `stock += n`（流水 6），补发 `stock -= n`（流水 7，条件扣减、不足整单回滚）；净变化为 0，但两笔流水都真实存在

> M4 将新增：Docker Compose 一键部署、前端联调、生产配置外置。
> M2 之前实现的认证/分类/商品接口见 Git 历史（本文件随里程碑滚动更新，保留最近两个里程碑的完整清单）。
