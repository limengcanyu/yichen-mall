# 易宸商城 v0.32.0 发布说明

> 发布日期：2026-12-23 ｜ schema：V30 → **V31** ｜ 后端 **869** 单测 ｜ 管理端 **220** / H5 **268** ｜ e2e **22 套 1331 项**

本次是 M39「多租户底座」：一套部署能开多家店，商品、订单、会员、营销与主数据按店铺隔离。存量数据零迁移——它们本来就是 `tenant_id = 0`，正好落在平台自营店上。

## 一、做了什么

### 1. 登录多了一个「店铺编码」

管理端登录页最上面多一格「店铺编码，留空进入平台自营（plat）」。填 `shop02` 就是登录二号店，看不到也碰不到别家的数据。

- 编码统一转小写，登录时大小写不敏感（`PLAT` 与 `plat` 等价）
- 店铺不存在与已停用返回同一句「店铺不存在或已停用」，不让人拿登录页探测有哪些店
- 令牌里带 `tid`，服务端据此决定这次请求属于哪家店；登录失败次数限流也按店铺分开计
- 老令牌（升级前签发、没有 `tid`）按平台自营处理，不会因为升级把人踢下线

### 2. 平台超管多了一页「店铺管理」

列表 + 新建/编辑抽屉 + 启停 + 一键初始化：

| 操作 | 说明 |
|---|---|
| 新建店铺 | 编码全表唯一（转小写）、同时建该店管理员账号（缺省 `admin` / `yichen123`）——没账号的店铺等于不可用 |
| 一键初始化 | 幂等播种 7 类基础主数据，已存在的类别跳过并在弹窗里列出 |
| 启停 | 停用后该店**新登录**直接拒绝；已签发令牌按 2 小时有效期自然过期，不主动踢人 |
| 编辑 | 只改名称/联系人/电话/到期时间/备注；编码是登录凭据与数据归属标识，创建后不可改 |

「店铺管理」只对平台自营（`tenant_id = 0`）的管理员可见、可用；子店管理员即便手敲 `#/tenants` 也会被前端守卫挡回工作台，后端再以 403「仅平台超管可管理店铺」兜底。

### 3. 初始化播种了什么

| 类别 | 内容 |
|---|---|
| 商品分类 | 数码电子 / 服饰鞋包 / 食品生鲜，3 条 |
| 运费规则 | 默认运费，满 99 免运费，基础运费 0 |
| 会员等级 | 普通 / 银卡 / 金卡 / 钻石，4 档（成长值 0/1000/5000/20000） |
| 签到规则 | 每日签到 5 分、连续 7 天额外 20 分 |
| 评价奖励 | 文字 10 分、带图再加 20 分 |
| 售后原因 | 10 条（含质量问题、运输破损等需要退货/换货的 4 条） |
| 满减活动 | 「开业满减」满 200 减 30、满 500 减 80，**默认停用**，想用自己开 |

不播种商品、优惠券、轮播图——这些是每家店自己选的货与运营位。

## 二、数据与接口

### 新增表 `sys_tenant`

```sql
CREATE TABLE sys_tenant (
  id BIGINT NOT NULL AUTO_INCREMENT,
  code VARCHAR(32) NOT NULL COMMENT '店铺编码，登录时使用',
  name VARCHAR(64) NOT NULL COMMENT '店铺名称',
  contact VARCHAR(32) DEFAULT NULL,
  phone VARCHAR(20) DEFAULT NULL,
  status TINYINT NOT NULL DEFAULT 1 COMMENT '1 启用 / 0 停用',
  expire_at DATETIME DEFAULT NULL COMMENT '到期时间，NULL 为长期',
  remark VARCHAR(255) DEFAULT NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted TINYINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_tenant_code (code)
);
```

`id = 0` 预置为 `plat`「易宸商城（平台自营）」，与全部存量数据的 `tenant_id` 默认值对齐。MySQL 默认 `sql_mode` 不含 `NO_AUTO_VALUE_ON_ZERO`，向自增列插 0 会被当成「生成新 id」，迁移脚本临时打开该选项再插入，保证平台店真的落在 0 上。

### 接口（6 个）

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/api/admin/tenants` | 平台超管 | 列表，支持 `keyword`（≤32 字，匹配编码与名称）与 `status` |
| POST | `/api/admin/tenants` | 平台超管 | 新建，编码转小写、建管理员账号 |
| PUT | `/api/admin/tenants/{id}` | 平台超管 | 编辑资料（编码不可改） |
| PUT | `/api/admin/tenants/{id}/status` | 平台超管 | 启停，平台自营不可停用 |
| POST | `/api/admin/tenants/{id}/bootstrap` | 平台超管 | 幂等初始化 7 类主数据 |
| GET | `/api/mall/tenant?code=` | 公开 | 按编码查店铺名，供后续多店铺入口使用 |

### 登录契约扩展

`POST /api/auth/login`、`/api/member/auth/{login,register}` 请求体加可选 `tenantCode`；管理端响应加 `tenant {id, code, name}`。

## 三、升级注意

1. **存量数据不用动**：所有业务表早就带 `tenant_id`（默认 0），V31 只是把「店铺」这个概念补上，平台自营店就是 id 0。
2. **定时任务按店跑**：订单超时关闭、自动确认收货改成遍历「启用租户」逐个执行，不再只跑 0 号店。
3. **子店登录方式**：管理端登录页填编码；H5 本轮不接多店铺入口（`/api/mall/tenant` 契约已就绪，留给 v2）。

## 四、测试

- 后端 868 → **869** 单测（新增「编辑时显式写可空字段」用例）；九模块 JaCoCo 门槛全过。
- 管理端 214 → **220**（新增 `utils/tenant.ts` 6 个纯函数用例），H5 保持 **268**；两端 lint 与 `vue-tsc --noEmit` build 全绿。
- 新增第 22 套 e2e `scripts/tenant_e2e.py` **88 项**：平台自营与公开接口 10、列表权限与筛选 8、新建与管理员账号 16、子店权限与跨店隔离 15、初始化 20、编辑 7、启停联动 12，收尾自动清理测试店铺。二十一套 1243 项 → **二十二套 1331 项**。
- OpenAPI 146 → **152** 端点，`summary` 仍 100%。

## 五、修复

- **编辑店铺时清空到期时间/联系人写不进去（e2e 发现）**：`updateById` 会跳过 null 字段，「到期时间改回长期」永远失败。编辑改为 `LambdaUpdateWrapper` 显式 `set` 五个可编辑字段，并补单测锁住这个语义。

## 六、其他

- 设计文档 `docs/设计_M39-多租户底座.md`（15 节，含 §14 实施记录与 §15 收口记录）。
- 明确不做：按店铺拆库/拆部署、店铺级域名、H5 多店铺入口与店铺首页、跨店数据汇总看板、店铺套餐计费与到期自动停用（到期只做展示与 `expired` 标记）、子店自助注册开店。
