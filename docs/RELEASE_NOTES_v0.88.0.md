# v0.88.0 · 管理端细粒度权限（角色—权限点，非超管只看得到自己管的那摊）

> 易宸商城 v0.88.0 · 2027-01-02

## 一句话

管理端此前只有一把钥匙：登录成 ADMIN 就 249 个端点全通——库管、财务、运营拿到同一个账号就是同一套权力。本版加一层**角色—权限点**：26 个权限点 / 11 个模块分组，超管是账号上的标记、不落角色，非超管按所绑**启用**角色的**并集**逐请求校验，越权直接 403。

## 为什么做

- `sys_user` 里原本**没有角色概念**，`AuthInterceptor` 只有三段前缀（`/api/admin/**` 要 ADMIN、`/api/member/**` 要 MEMBER、其余按登录态），登录签发 JWT 时 role 硬编码成 ADMIN。
- 后果是**仓库管理员也能改成本价、也能审自己提交的盘点、也能给自己发券**；反过来想给财务只看应付，只能再开一个全权账号。
- 本期只解决「谁能调哪个接口」（功能级权限），不做行级数据权限（同租户内一律可见）、不做动态菜单配置（菜单跟着权限点走，仍是代码里的一份清单）。

## 怎么用

1. **超管**：`sys_user.super_admin = 1` 的账号跳过全部权限点校验，`GET /api/admin/me/permissions` 返回 `{superAdmin:true, perms:[26 个], roles:[]}`。**升级即全量超管**（见「升级注意」）。
2. **建角色**：管理端 `#/roles` → 「新增角色」填编码（`^[a-z][a-z0-9_-]{1,31}$`，2–32 位、小写字母开头，保存时统一转小写；**创建后不可改码**）、名称、备注、排序。
3. **配权限**：角色行「配置权限」→ 720px 抽屉里 26 个点按 11 组两列勾选，组头 `indeterminate`；保存是**整组覆盖**（传 `[]` 清空、传数组替换），未知编码整单拒绝（`未知权限点：foo:bar`），重复项自动去重。
4. **分配**：`#/users` → 「分配角色」多选（同样整组覆盖，传 `[]` 即收回全部角色）。超管行按钮 disabled（`超级管理员不需要角色（也不参与角色分配）`）；**不能改自己的角色**（避免把自己锁在门外）。
5. **生效**：下一次请求即生效（缓存按 userId、写路径全量 `invalidate()`）；登录后管理端拉一次 `me/permissions`，侧边菜单按权限过滤、直达无权限路由会被守卫弹回并 toast。

## 权限点（26 点 / 11 组）

| 组 | 权限点（编码 · 中文名） |
|---|---|
| 工作台 | `dashboard:view` 查看工作台 |
| 商品 | `catalog:view` 查看商品与分类 · `catalog:edit` 维护商品与分类 |
| 库存 | `stock:view` 查看库存与流水 · `stock:adjust` 调整库存 · `stocktake:view` 查看盘点 · `stocktake:manage` 管理盘点 |
| 订单 | `order:view` 查看订单 · `order:ship` 订单发货 · `order:edit` 处理订单（取消/备注/开票） |
| 售后 | `refund:view` 查看售后 · `refund:audit` 审核售后 |
| 会员 | `member:view` 查看会员 · `member:edit` 维护会员与等级 |
| 营销 | `mkt:view` 查看营销 · `mkt:edit` 维护营销 |
| 评价 | `comment:view` 查看评价 · `comment:moderate` 处理评价 |
| 采购 | `purchase:view` 查看采购 · `purchase:edit` 维护采购 |
| 财务 | `finance:view` 查看财务 · `finance:edit` 财务制单 |
| 系统 | `system:view` 查看系统运维 · `system:manage` 运维操作 · `rbac:manage` 角色与管理员 · `tenant:manage` 店铺管理 |

规则集中在 `PermissionRules.of(method, path)` 一个纯函数里，`PermCodes` 是编码与中文名的唯一来源。**没有给 249 个方法逐个加注解**——按资源段 + 是否读方法推导，读走 `*:view`、写走 `*:edit`；三段特例：`orders/{id}/ship` 与 `orders/ship/import*` → `order:ship`，`skus/{id}/stock` 与 `skus/stock/import*` → `stock:adjust`，`stock-logs` 非 GET → `stock:adjust`。未登记的资源段运行时兜底 `rbac:manage`（宁可少放行，不可漏放行），并由 `PermissionCoverageTest` 扫全部 Controller 断言「每个端点都落到已知权限点、没有静默兜底」。

403 文案固定带中文名与编码，方便对着文档改：

```
无权执行「查看订单」（order:view），请联系店铺管理员分配权限
```

## 表与实现

- `V67__rbac.sql`：`sys_role`（`code/name/remark/built_in/sort_no/status` + 租户 + 逻辑删）、`sys_role_permission`（角色 × 权限点编码）、`sys_user_role`（`uk_user_role(tenant_id,user_id,role_id)`）；`sys_user` 加 `super_admin`（存量全置 1、新建默认 0）。
- **三张关系表只物理删**、`sys_role` 走逻辑删——所以**删掉的编码可以重建**（唯一性只算未删行），权限点行随角色删除一起物理清掉。
- `RbacService`：`permsOf`（账号不存在/停用 → 空集；超管 → `{"*"}`；否则缓存并集）、`rolesOf`（**只返回启用角色**）、`hasOtherRbacHolder`、`invalidate`；缓存用 `LocalTtlCache`（按 userId、超管不进缓存）。
- `TenantBootstrapService` 播种 9 类 → **10 类**：新店自动带 4 个内置角色（运维 / 仓储 / 财务 / 审计），补齐不覆盖；`scripts/tenant_e2e.py` 的「N 类主数据」断言同步改 10。
- 安全兜底：**本店至少保留 1 名能管权限的管理员**（撤销最后一个 `rbac:manage` 会被拒）；内置角色不可删；有管理员绑定的角色不可删（文案带人数）。RBAC 表异常时**放行并 warn**（fail-open，不给权限系统当单点）。

## 验收

- 后端单测 **2302**（M91 新增 52 例：PermCodes 7 / PermissionRules 10 / PermissionInterceptor 7 / RbacService 11 / RbacRoleService 15 / PermissionCoverage 2），`mvn -o clean verify` 全绿、覆盖率门槛通过。
- 管理端 62 文件 **941 例**（新增 `utils/rbac.spec.ts` 11 例）+ lint + `vue-tsc --noEmit` + `build`（index 311.58 kB gzip 109.56）四项全过。
- **第 65 套 e2e `scripts/rbac_e2e.py` 92 项**：26 点目录、超管全放行、7 类角色校验、大写转小写与改码无效、权限整组覆盖去重与未知码整单拒绝、管理员整组覆盖幂等、非超管按点放行与 403 文案、发货落 `order:ship` 调库存落 `stock:adjust`、多角色并集去重与停用角色不参与、不能改自己 / 超管不分配 / 内置不可删 / 有绑定不可删、未登记段兜底 `rbac:manage`、无令牌 401 与会员令牌 403，清场后四张表断回基线。全量回归 `ci-e2e.sh` 共 **65 套**。
- 真机验收截图（`docs/screenshots/`）：`admin-roles.png`、`admin-roles-perms.png`、`admin-users.png`、`admin-rbac-denied.png`（非超管菜单收缩到 14 项 + 无权访问 toast + 回退供应商页）。

## 不做（记在案）

行级数据权限（同租户内数据一律可见）、动态菜单配置、`@RequirePermission` 注解双轨、权限点 CRUD（26 点是代码常量）、模板跨店下发、管理员增删（本期只做角色分配）、超管标记转让与取消的接口。

## 升级注意

- **全新库要看清「谁建了第一个管理员」（本版未覆盖，已由 [v0.88.1](../CHANGELOG.md) 修复）**：`V67` 的 `UPDATE sys_user SET super_admin = 1` 只覆盖迁移执行那一刻**已存在**的行；全新库里 `sys_user` 是空的，而 `AdminInitializer`（平台首个 admin）与 `TenantService.createAdmin`（新店 owner）都在 Flyway 之后才建号，会拿到列默认值 `0` → 零权限管理员。**请直接用 v0.88.1**，或在 v0.88.0 上手工执行 `UPDATE sys_user SET super_admin = 1 WHERE username = 'admin'`。
- **升级即全量超管**：`V67` 把存量 `sys_user` 全部置 `super_admin = 1`，保证升级后没人被锁在门外；**上线后请手工 SQL 收窄**（对需要限权的账号 `UPDATE sys_user SET super_admin = 0 WHERE username = '...'` 再分配角色），否则等于没开闸。本期不提供「取消超管」的接口，就是要让这一步必须有人显式做。
- 新库 / 新店由 `TenantBootstrapService` 播种 4 个内置角色（默认空权限点，需自行勾选），超管账号无需角色。
- 关掉整套校验：`yichen.mall.rbac.enabled = false`（立即回到「ADMIN 全通」的老行为，用于灰度回退）。
