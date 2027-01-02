# M91 设计 · 管理端细粒度权限（角色—权限点）

> 版本：v0.88.0 ｜ 里程碑：M91 ｜ 前序：M90 写接口幂等键（v0.87.0）
> 一句话：现在 `/api/admin/**` 只认 `role=ADMIN` 一刀切——运营、财务、仓储共用同一个账号，操作留痕能记下是谁，却拦不住他点什么。

## 1. 背景与要解决的问题

### 1.1 现状（M0~M90 的真实状态）

- **没有角色表**。`sys_user` 只有 `username / password / nickname / status / tenant_id`，**没有 role 列**；登录签发 JWT 时把 `role` 硬编码成 `ADMIN`（会员走另一套 `ums_member`，`role=MEMBER`，游客 `GUEST`）。
- **校验只有三段前缀**。`AuthInterceptor` 里就三条：`/api/admin/**` 必须 `ADMIN`、`/api/member/**` 必须 `MEMBER`、`/api/auth/**`（登录之外）必须 `ADMIN`。**同一个 ADMIN 令牌能打全部 249 个端点**。
- **前端只有一道 `platformOnly`**。`router.ts` 里店铺管理、店铺运营两条路由用 `meta.platformOnly` 挡子店管理员，其余 42 个页面谁都进得去。
- **审计记人不记权**。M89 的操作留痕能回答「谁在什么时候调了哪个接口」，但没法回答「他凭什么能调」；`@AuditAction` 是**事后留痕**，不是事前拦截。

### 1.2 造成的问题

| 场景 | 现在会发生什么 |
|---|---|
| 仓储账号误点「登记付款」 | 直接成功，资金账户余额被改，只能靠人工对账发现 |
| 运营账号改商品成本价 | 直接成功，采购金额与毛利口径一起漂 |
| 新人上手给一个账号 | 只能给「全都能干」，没有最小权限 |
| 离职交接 | 只能改密码，或整块禁用账号 |
| 事故追责 | 只有操作记录，没有「本不该有权限」的判定依据 |

### 1.3 目标

在不引入 Spring Security 的前提下（本仓鉴权是自写 `AuthInterceptor`，不改造骨架），加一层**权限点校验**：

1. 管理员可建角色、勾权限点、把角色分给管理员，一人可多角色（权限取并集）。
2. 每个 `/api/admin/**` 端点都归属到**确定的权限点**，没有归属的端点必须在白名单里显式列名（静态检查守门）。
3. 无权限时**明确拒绝**：403 + 「无权执行「订单发货」」，不是笼统的「禁止访问」。
4. 前端菜单/按钮跟着权限走，但**后端是唯一判据**（前端隐藏只是体验）。
5. 向后兼容：升级瞬间**存量管理员全部视为超管**，既有账号与既有 64 套 e2e 一行不改就能跑。

## 2. 口径与非目标

### 2.1 核心口径

1. **超管是标记，不是角色**：`sys_user.super_admin=1` → 跳过全部权限点校验（但租户隔离照旧）。`V67` 迁移把**存量所有 `sys_user` 置 1**；之后新建管理员默认 0，**但两条「建号即要用」的路径必须显式置 1**——`AdminInitializer`（平台首个 admin）与 `TenantService.createAdmin`（新店 owner）。原因：干净库上 Flyway 先跑完（那时 `sys_user` 还是空的，`UPDATE` 覆盖不到），账号是应用启动后才建的，只靠迁移会得到一个零权限管理员（v0.88.0 首跑在 CI 干净卷上就这么挂过）。超管不落 `sys_user_role`，因此不存在「把超管角色删了导致锁死」的风险。
2. **权限 = 所绑角色的权限点并集**；没有任何角色且 `super_admin=0` 的管理员 → **无权执行任何 `/api/admin/**`**（连工作台都进不去），这是安全默认。
3. **粒度是「模块 + 动作」两段**（`order:ship`），不是「一个端点一个点」，也不是「一个页面一个点」。理由：249 个端点逐个配点没人能配明白；页面级又太粗（订单页的「查看」和「发货」必须能分开）。
4. **规则集中在代码里，不在数据库里**：`PermissionRules` 是唯一映射函数 `(method, path) → permCode`，权限点名与中文名由 `PermCodes` 枚举定义。数据库只存「角色勾了哪些点」，不存点定义——避免「表里有点、代码里没实现」的孤儿权限。
5. **判据在拦截器，不在注解**：新增 `PermissionInterceptor`，注册在 `AuthInterceptor` 之后（此时 `LoginContext` 已写好）。不采用给 249 个方法加 `@RequirePermission` 的方式——漏挂一个注解就是越权，而漏一条规则会被静态检查抓住。
6. **权限变更即时生效**：`role → perms` 与 `user → perms` 走 `LocalTtlCache`（60 秒），**所有写路径（改角色、改点、改用户角色、启停角色）必须 `invalidate()`**，与 M48-4 的三缓存同一纪律。
7. **租户隔离照旧**：三张新表都带 `tenant_id`，由 `TenantLineInnerInterceptor` 自动追加条件；`rbac:manage` 只能管本租户的角色与管理员，跨店管理仍只有 `/api/admin/tenants/**`（`platformOnly` + `tenant:manage`）。

### 2.2 明确不做

- 不做**数据行级权限**（部门、数据范围、只看自己店铺的订单）——本仓是单店 B2C，没有组织架构。
- 不做**动态菜单/路由**（后端下发菜单树）。菜单仍是前端写死的，只是按 `perms` 过滤显示。
- 不做 `@RequirePermission` 注解与 URL 规则双轨：只有 URL 规则一份。
- 不做权限点的 CRUD（管理员不能自定义新权限点）；不做权限模板跨店下发（`TenantBootstrapService` 只播种内置角色）。
- 不做操作二次确认、审批流、临时提权、权限申请单。
- 不动 `role=ADMIN/MEMBER/GUEST` 这套 JWT 声明——权限点是**ADMIN 内部**的第二层，`role` 仍是第一层。
- 不做「按接口耗时/调用量」的权限诱导分析；不做权限变更通知。

## 3. 表设计（V67）

```sql
-- 1) 超管标记
ALTER TABLE `sys_user` ADD COLUMN `super_admin` TINYINT NOT NULL DEFAULT 0
  COMMENT '超管标记：1 跳过权限点校验' AFTER `status`;
UPDATE `sys_user` SET `super_admin` = 1;   -- 存量管理员全部按超管处理，避免升级即锁死

-- 2) 角色
CREATE TABLE IF NOT EXISTS `sys_role` (
    `id`         BIGINT       NOT NULL AUTO_INCREMENT,
    `tenant_id`  BIGINT       NOT NULL DEFAULT 0,
    `code`       VARCHAR(32)  NOT NULL COMMENT '角色编码，创建后不可改',
    `name`       VARCHAR(64)  NOT NULL COMMENT '角色名称',
    `remark`     VARCHAR(255) DEFAULT NULL,
    `built_in`   TINYINT      NOT NULL DEFAULT 0 COMMENT '1 内置角色，不可删不可改编码',
    `sort_no`    INT          NOT NULL DEFAULT 10,
    `status`     TINYINT      NOT NULL DEFAULT 1 COMMENT '1 启用 0 停用',
    `created_at` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `deleted`    TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    KEY `idx_role_tenant_sort` (`tenant_id`, `sort_no`)
) COMMENT = '管理端角色';

-- 3) 角色权限点（整组覆盖，物理删）
CREATE TABLE IF NOT EXISTS `sys_role_permission` (
    `id`        BIGINT      NOT NULL AUTO_INCREMENT,
    `tenant_id` BIGINT      NOT NULL DEFAULT 0,
    `role_id`   BIGINT      NOT NULL,
    `perm_code` VARCHAR(64) NOT NULL,
    `created_at` DATETIME   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_role_perm` (`tenant_id`, `role_id`, `perm_code`),
    KEY `idx_role_perm_role` (`role_id`)
) COMMENT = '角色—权限点';

-- 4) 用户—角色（物理删）
CREATE TABLE IF NOT EXISTS `sys_user_role` (
    `id`        BIGINT     NOT NULL AUTO_INCREMENT,
    `tenant_id` BIGINT     NOT NULL DEFAULT 0,
    `user_id`   BIGINT     NOT NULL,
    `role_id`   BIGINT     NOT NULL,
    `created_at` DATETIME  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_user_role` (`tenant_id`, `user_id`, `role_id`),
    KEY `idx_user_role_user` (`user_id`)
) COMMENT = '管理员—角色';
```

**三条建表决定（都是踩过坑换来的）**：

1. `sys_role` **不建带 `deleted` 的唯一键**：建了之后再删同名角色会撞键（M30/M31/M49 同款坑）。`code` 唯一性由 Service 现查校验（含 `deleted=0` 条件）。
2. `sys_role_permission` 与 `sys_user_role` **建了不带 `deleted` 的唯一键**，因此这两张表**只物理删、不做逻辑删**：`del_flag` 一律不加，删除走 `@Delete` 注解方法。M90 的教训——全局 `logic-delete-field: deleted` 会把 `delete(wrapper)` 改写成 `UPDATE deleted=1`，行留在表里还会撞唯一键。所以「整组覆盖」与「解绑角色」都必须用注解 SQL：
   - `RolePermissionMapper.deleteByRole(tenantId, roleId)`（`@Delete`）
   - `UserRoleMapper.deleteByUser(tenantId, userId)`、`deleteByRole(tenantId, roleId)`
3. `sys_role_permission` 不存「权限点中文名/分组」——那些在 `PermCodes` 枚举里，前端勾选树由 `GET /api/admin/permissions` 现算下发。

### 3.1 内置角色（每租户播种，`TenantBootstrapService` 加第 10 类）

| code | 名称 | 权限点 |
|---|---|---|
| `ops` | 运营 | `dashboard:view` `catalog:view` `catalog:edit` `mkt:view` `mkt:edit` `member:view` `member:edit` `comment:view` `comment:moderate` `order:view` `refund:view` `stock:view` |
| `warehouse` | 仓储 | `dashboard:view` `catalog:view` `stock:view` `stock:adjust` `stocktake:view` `stocktake:manage` `order:view` `order:ship` `purchase:view` `purchase:edit` |
| `finance` | 财务 | `dashboard:view` `order:view` `refund:view` `refund:audit` `purchase:view` `finance:view` `finance:edit` `system:view` |
| `auditor` | 只读审计 | `dashboard:view` `order:view` `refund:view` `purchase:view` `finance:view` `stock:view` `member:view` `system:view` |

播种幂等：按 `code` 现查存在即跳过；**权限点是「补齐」不是「覆盖」**——内置角色被人工改过，重跑播种不还原（避免把用户的自定义改回去）。`built_in=1`，不可删、不可改 `code`。

## 4. 权限点与路径映射

### 4.1 权限点清单（30 个，`PermCodes` 枚举唯一真源）

| 分组 | 权限点 | 中文名 | 覆盖路径（`/api/admin` 之后） |
|---|---|---|---|
| 工作台 | `dashboard:view` | 查看工作台 | `dashboard` |
| 商品 | `catalog:view` | 查看商品与分类 | GET `categories` `spus` `skus` `files` |
| 商品 | `catalog:edit` | 维护商品与分类 | 非 GET `categories` `spus` `skus` |
| 库存 | `stock:view` | 查看库存与流水 | GET `stock-logs` `inventory/*` |
| 库存 | `stock:adjust` | 调整库存 | 非 GET `stock-logs` `skus/*/stock*` |
| 库存 | `stocktake:view` | 查看盘点 | GET `stocktakes` `stocktake-reasons` |
| 库存 | `stocktake:manage` | 管理盘点 | 非 GET `stocktakes` `stocktake-reasons` |
| 订单 | `order:view` | 查看订单 | GET `orders` |
| 订单 | `order:ship` | 订单发货 | `orders/*/ship` `orders/ship/import*` |
| 订单 | `order:edit` | 处理订单（取消/备注/开票） | 其余 `orders` `order-invoices` 写 |
| 售后 | `refund:view` | 查看售后 | GET `refunds` `refund-reasons` `refund-analysis` |
| 售后 | `refund:audit` | 审核售后 | 非 GET `refunds` `refund-reasons` |
| 会员 | `member:view` | 查看会员 | GET `members` `members/rfm` `member-levels` |
| 会员 | `member:edit` | 维护会员与等级 | 非 GET `members` `member-levels` `sign-in-rule` |
| 营销 | `mkt:view` | 查看营销 | GET `coupons` `promotions` `flash-sales` `point-exchanges` `banners` `freight-rule` `comment-reward-rule` `discount` |
| 营销 | `mkt:edit` | 维护营销 | 非 GET 上述 |
| 评价 | `comment:view` | 查看评价 | GET `comments` |
| 评价 | `comment:moderate` | 处理评价 | 非 GET `comments` |
| 采购 | `purchase:view` | 查看采购 | GET `suppliers` `replenish` `purchase-returns` `supplier-reconcile` `supplier-eval` `supplier-quality` |
| 采购 | `purchase:edit` | 维护采购 | 非 GET 上述 |
| 财务 | `finance:view` | 查看财务 | GET `payables` `prepayments` `prepayment-refunds` `payment-accounts` `expenses` `cash-transfers` `account-closes` `bank-statements` `purchase-invoices` `settlements` `recon` `payments` |
| 财务 | `finance:edit` | 财务制单 | 非 GET 上述 |
| 系统 | `system:view` | 查看系统运维 | GET `oper-logs` `job-runs` `exports` |
| 系统 | `system:manage` | 运维操作 | 非 GET `job-runs` |
| 系统 | `rbac:manage` | 角色与管理员 | `roles` `users` `role-permissions` |
| 系统 | `tenant:manage` | 店铺管理 | `tenants`（叠加 `platformOnly`） |

**白名单（不设权限点，全部登录即用）**：`/api/admin/profile*`（改自己密码/昵称）、`/api/admin/me/*`（我的权限）、`GET /api/admin/permissions`（勾选树）、`/api/admin/auth/*`。

### 4.2 映射规则（`PermissionRules`）

```
of(method, path):
  1. 去 /api/admin 前缀，取第一段 seg1（第二段 seg2 备用）
  2. 命中白名单（prefix 列表） → null（放行，不校验）
  3. 命中特例表（按 seg1 + seg2 精确匹配，如 ("orders", "ship") → order:ship） → 该点
  4. 查 seg1 到模块的映射表 → 得到模块名
  5. GET/HEAD → `{module}:view`，其余 → `{module}:edit`
```

- `path` 的路径变量（`{id}`、`123`）不参与判定——**只按资源段判定**，否则 `orders/1/ship` 与 `orders/9/ship` 会变成两条规则。
- `orders/ship/import`、`orders/ship/import/preview`、`orders/{id}/ship` 三者同属 `order:ship`（`seg1=orders` + `seg2` 是 `ship` 或 `{id}` 且 `seg3=ship`）。
- 未命中模块映射 → **返回 `catalog:view` 之外的 `null` 前先抛静态检查错**（见 §8）；运行时兜底为 `rbac:manage`（比放行安全，比 500 友好）。

### 4.3 拒绝响应

```json
{"code": 403, "msg": "无权执行「订单发货」（order:ship），请联系店铺管理员分配权限", "data": null}
```

HTTP 403 + `code=403`（复用 `ResultCode.FORBIDDEN`，`msg` 动态拼）。前端拦截器对 403 统一 toast，不跳登录。

## 5. 实现

### 5.1 分层

| 类 | 职责 |
|---|---|
| `PermCodes` | 枚举：`code` / `name` / `group`，唯一真源 |
| `PermissionRules` | 静态纯函数 `of(method, path)` → `String`（null = 放行）；`WHITELIST`、`MODULES`、`SPECIALS` 常量表 |
| `PermissionInterceptor` | `preHandle`：超管直放 → 取 `PermCodes` 所需点 → `RbacService.permsOf` 判断 → 403 |
| `RbacService` | 表操作与权限聚合唯一实现；缓存 `permsOf`；所有写路径 `invalidate()` |
| `RoleController` / `AdminUserController` / `PermissionController` | 10 个端点 |

### 5.2 缓存

- key：`tenantId + ":" + userId`，value：`Set<String>` 权限点（**超管不进缓存**，每次直判标记）。
- 失效：新建/编辑/删除角色、改角色权限、改用户角色、启停角色 → `rbacCache.invalidate()`（**全局失效**，不做细粒度——RBAC 写操作稀少，全失效最不容易错）。
- 实现必须是 `LocalTtlCache`（M48-4 纪律：本仓只有这一份本地缓存实现），`yichen.mall.rbac.cache-seconds` 默认 60，`<=0` 关闭缓存。

### 5.3 端点（10 个）

| 方法 | 路径 | 权限点 | 说明 |
|---|---|---|---|
| GET | `/api/admin/permissions` | 白名单 | 权限点清单（分组 + code + name），供勾选树 |
| GET | `/api/admin/roles` | `rbac:manage` | 角色列表（带 `userCount` / `permCount`） |
| POST | `/api/admin/roles` | `rbac:manage` | 新建（`code` 小写 2–32 位 `[a-z][a-z0-9_-]*`，本店唯一） |
| PUT | `/api/admin/roles/{id}` | `rbac:manage` | 改名称/备注/排序/状态（`code` 不可改） |
| DELETE | `/api/admin/roles/{id}` | `rbac:manage` | 删除（`built_in=1` 拒绝；有管理员绑定拒绝） |
| GET | `/api/admin/roles/{id}/permissions` | `rbac:manage` | 该角色的权限点 |
| PUT | `/api/admin/roles/{id}/permissions` | `rbac:manage` | **整组覆盖**（未知 code 拒绝；停用角色不可改） |
| GET | `/api/admin/users` | `rbac:manage` | 管理员列表（带角色、超管标记） |
| PUT | `/api/admin/users/{id}/roles` | `rbac:manage` | 整组覆盖该管理员的角色；**不能改超管的角色，也不能把超管标记从接口里给出** |
| GET | `/api/admin/me/permissions` | 白名单 | `{superAdmin, perms[], roles[{code,name}]}` |

### 5.4 关键的几个「不做蠢事」

1. **不能自己给自己加权限**：`PUT /users/{id}/roles` 若目标是自己，且本店只剩一个超管之外的 `rbac:manage` 持有者……本仓口径简单化——**禁止修改自己的角色**（「不能给自己改权限」），要改自己找别人；超管账号也不允许改自己（防误操作把自己降级）。
2. **不允许把最后一个 `rbac:manage` 撤销掉**：改动前统计「本租户内拥有 `rbac:manage` 的启用管理员数」，若撤销后为 0 → 拒绝（「本店需至少保留 1 名可管理权限的管理员」）。
3. **超管不能被删除或降级**：`super_admin` 列不在任何 DTO 里，接口无法改；删管理员接口本期不做（本仓没有删管理员需求）。
4. **停用角色等于零权限**：`status=0` 的角色其权限点不参与并集，但绑定关系保留（再启用即恢复）。
5. **权限点变化不影响 JWT**：令牌里没有权限点，只带 `role`/`userId`/`tid`，所以权限调整不需要重新登录。

## 6. 前端（管理端）

- `GET /api/admin/me/permissions` 在登录成功后拉一次，存 `utils/rbac.ts` 的状态（内存 + `sessionStorage`，键 `yc_perms`）。
- **菜单与权限共用一个来源** `utils/menus.ts`：每条菜单项带 `path / title / perm / group`，`MENUS` 是侧边栏与守卫的唯一数据源；`router.ts` **不再**逐条写 `meta.perm`（46 条路由逐个标注容易与菜单漂移，两份事实必然有一处过期）。`beforeEach`：`superAdmin` 放行；`menuOfPath(to.path)` 查不到（登录 / 无权 / 404）放行；查到但 `perm` 不在 `perms` 里 → 跳 `firstPermittedPath()`（优先 `/dashboard`，无权限则第一个可进项）并 toast「无权访问「订单管理」（order:view），请联系店铺管理员分配权限」。
- 侧边菜单按 `perms` 过滤同一份 `MENUS`（`filterMenus`），空分组整体隐藏。
- **不做按钮级 `v-perm` 指令**：本期粒度到「模块 + 动作」，页面内的按钮由后端 403 兜底（如 `order:ship` 与 `order:view` 同属订单模块，同一页面里既能看到列表也可能点不了发货）。指令式隐藏留待后续按需再引入，避免与菜单/守卫形成第三份事实。
- 新增页面 `#/roles`（角色权限）：表格 5 列（编码 / 名称 / 备注 / 权限数 / 管理员数 + 状态）+ 720px 抽屉（基本信息 + 26 点 11 组两列勾选，组级 `indeterminate`）；`#/users`（管理员）：列表带超管标记与角色 tag + 「分配角色」抽屉（多选）。
- 两个页面都受 `rbac:manage` 保护：非超管且无该点时 `#/roles`、`#/users` 不在菜单里，直达也被守卫弹回。

## 7. 边界与失败处理

| 情况 | 处理 |
|---|---|
| RBAC 表查询异常 | **fail-open 放行**（与 M90 幂等一致：辅助设施故障不能把管理端全锁死），`log.warn` 带异常 |
| 权限点缓存未命中 | 回源查库，`LocalTtlCache.get` 自带 per-key 锁 |
| `sys_role.code` 撞车（并发建同名） | 现查 + 唯一索引兜底，报「角色编码已存在」 |
| 角色权限传了不存在的 code | 整单拒绝，列出第一个非法 code |
| 角色被删但仍在缓存里 | 删除时全局 `invalidate()` |
| 子店管理员访问 `tenants` | 先 `tenant:manage` 后 `platformOnly`，两道都过才放行 |
| e2e 用 admin 账号 | admin `super_admin=1` → 全部放行，64 套脚本零改动 |

## 8. 测试与验收

### 8.1 单测（目标 ≥ 60 例）

| 类 | 覆盖点 |
|---|---|
| `PermCodesTest` | code 唯一、group 非空、命名 `module:action`、总数与文档一致 |
| `PermissionRulesTest` | **静态全覆盖**：扫描全部 `@RestController` 的 `/api/admin` 映射，逐一断言 `of()` 非 null 或在白名单；白名单里的路径确实存在；`GET→view`/`POST→edit` 分组；路径变量不影响判定；`orders/*/ship` 系列都命中 `order:ship` |
| `RbacServiceTest` | 超管直放；无角色→空集；多角色并集；停用角色不计；缓存命中与 `invalidate`；`releaseNeverUsesLogicalDeleteWrapper` 同款守门（`verify(mapper, never()).delete(any())`） |
| `PermissionInterceptorTest` | 白名单放行、无点放行、有点 403 文案、超管 403 也不会出现、fail-open |
| `RoleServiceTest` | code 校验、内置不可删、有绑定不可删、整组覆盖、非法 code、最后一个 `rbac:manage` 保护、不能改自己角色 |
| 控制器测试 | 10 个端点的参数校验与错误码 |

### 8.2 e2e（第 65 套 `scripts/rbac_e2e.py`，目标 ≥ 80 项）

1. 超管：`admin` 能打全部抽样端点；`GET me/permissions` 返回 `superAdmin=true`。
2. 建「仓储」角色只勾 `order:ship` + `order:view` → 新建管理员 `wh1` 绑该角色 → 用它登录：
   - `GET /api/admin/orders` 200；`PUT /api/admin/orders/{id}/ship` 200；
   - `POST /api/admin/refunds/{id}/approve` **403 + 文案含「re​fund:audit」**；
   - `GET /api/admin/payables` **403**；`GET /api/admin/profile` 200（白名单）。
3. 整组覆盖：把该角色权限改成只剩 `dashboard:view` → 同令牌（不重登）下一次请求即 403（验证缓存 `invalidate`）。
4. 停用角色 → 权限清空；再启用 → 恢复。
5. 多角色并集：再建一个角色勾 `finance:view` 绑同一人 → 两个点都能用。
6. 保护规则：内置角色不可删；有绑定的角色不可删；最后一个 `rbac:manage` 不可撤销；不能改自己的角色。
7. 权限点清单端点：返回 30 个点、12 个分组、无重复。
8. 审计联动：`PUT /roles/{id}/permissions` 落一条 `rbac:manage` 的操作留痕。
9. 清场：删测试角色与管理员、断言角色数回基线。

### 8.3 验收门槛

- 后端全量 `clean verify`；H5 四项（本期 H5 不改，照跑）；管理端四项（lint / vue-tsc / vitest / build）。
- 全量 `bash scripts/ci-e2e.sh`（**65 套**）。
- 文档：本文件 + `CHANGELOG` + `RELEASE_NOTES_v0.88.0` + `AGENTS.md` + `README` 徽章 + `docs-site/guide/plan.md` + `release.yml` job。
- 真机验收：管理端建角色 → 绑管理员 → 用该管理员登录看菜单只剩对应项 → 无权限按钮不显示 → 直接敲 URL 被挡回工作台。

## 9. 升级注意与后续

- **升级即全量超管**：`V67` 把存量管理员全置 `super_admin=1`，所以升级后「什么都没变」——这是刻意的，否则第一次部署就把所有人锁在门外。要开始用细粒度权限，得先建角色、再给管理员绑角色、再把超管标记留着只给 1~2 个人（本期没有「取消超管标记」的接口，属于已知限制，写在 RELEASE_NOTES 里）。
- **`code` 创建后不可改**：与店铺编码、商品编码同一纪律（改编码等于换语义）。
- 后续可做（不在本期）：超管标记的转让/取消、管理员增删、权限点自定义、数据范围（只看自己店铺）、登录二次校验（敏感操作用密码确认）、权限变更审计的差异明细。
