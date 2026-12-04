# API.md — 已实现接口清单

> 基础地址：`http://localhost:8081`。除标注"公开"外均需 `Authorization: Bearer <token>`。
> 响应统一结构：`{"code":0,"msg":"成功","data":...}`；分页 data 为 `{"total":N,"records":[...]}`。

## 认证

| 方法 | 路径 | 鉴权 | 说明 |
|------|------|------|------|
| GET | /api/ping | 公开 | 探活 |
| POST | /api/auth/login | 公开 | 登录，返回 accessToken 与有效期（分钟） |
| GET | /api/auth/me | 登录 | 当前用户 userId/username |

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
| DELETE | /{id} | 逻辑删除；有子分类时返回业务错误 1000「请先删除子分类」 |
| GET | /tree | 全量分类树（children 嵌套，按 sort 升序） |

## 商品 SPU/SKU（/api/admin/spus）

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | / | 创建商品（SPU+SKU 同事务）：`{name, categoryId, subTitle?, mainImage?, skus:[{name, price, stock}]}`，新建商品默认下架(status=0) |
| GET | /?pageNo=&pageSize=&categoryId=&name= | 分页查询，name 模糊匹配 |
| GET | /{id} | 详情，含 skus 列表 |
| PUT | /{id}/status | 上/下架 `{status: 0|1}` |

## 错误码速查

| code | 含义 |
|------|------|
| 0 | 成功 |
| 400 | 参数错误（含 @Valid 校验失败，msg 带字段名） |
| 401 | 未登录或凭证失效 |
| 500 | 系统繁忙（未知异常降级） |
| 1000 | 通用业务错误（如「请先删除子分类」「用户名或密码错误」复用 400 段） |

## 购物车（/api/cart，登录用户）

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | / | 购物车列表（含 SKU 名称/价格快照、库存、小计），失效 SKU 自动清理 |
| POST | /items | 加购 `{skuId, quantity}`（同一 SKU 数量累加） |
| PUT | /items | 修改数量 `{skuId, quantity}`（1~999） |
| DELETE | /items/{skuId} | 移除单个购物项 |
| DELETE | /clear | 清空购物车 |

存储：Redis Hash，key `yichen:cart:{userId}`。

## 订单（/api/orders，登录用户）

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | / | 购物车结算下单 `{skuIds:[], remark?}` → 锁定库存 → 待支付订单，并移除已购购物项 |
| GET | /?pageNo=&pageSize=&status= | 我的订单分页 |
| GET | /{id} | 订单详情（含明细，SKU 名称/价格为下单快照） |
| PUT | /{id}/pay | 模拟支付：待支付→已支付，锁定库存转正式扣减 |
| PUT | /{id}/cancel | 取消：待支付→已取消，回补库存 |
| PUT | /{id}/confirm | 确认收货：已发货→已完成 |

## 管理端订单（/api/admin/orders）

| 方法 | 路径 | 说明 |
|------|------|------|
| PUT | /{id}/ship | 发货：已支付→已发货 |

## 订单状态机

```
待支付(0) → 已支付(1) → 已发货(2) → 已完成(3)
待支付(0) → 已取消(4)（用户取消 / 超时自动关闭，默认 30 分钟轮询）
```

## 库存模型（pms_sku）

- `stock`：可用库存；`locked_stock`：锁定库存
- 下单：`stock -= n, locked_stock += n`（原子条件更新，可用不足则失败）
- 支付：`locked_stock -= n`；取消/超时：`stock += n, locked_stock -= n`

> M3 将新增：支付回调（替换模拟支付 PUT /{id}/pay）。
> M2 之前实现的认证/分类/商品接口见 Git 历史（本文件随里程碑滚动更新，保留最近一个里程碑的完整清单）。
