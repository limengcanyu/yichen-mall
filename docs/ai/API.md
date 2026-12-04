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

> M2 将新增：购物车 /api/cart/*、订单 /api/order/*（下单/取消/详情/分页）。
