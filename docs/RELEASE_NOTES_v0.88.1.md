# v0.88.1 · 干净库上「第一个管理员」拿不到超管标记

补丁版。功能代码零改动（26 个权限点、端点、前端页面一律不动），修的是 v0.88.0 在**干净库/全新环境**上必挂的一处引导缺陷——也就是 v0.88.0 的 CI 双红。

## 红了什么

v0.88.0 的 CI run `53236698603`（head `e5220f7`）：三个 Frontend job 绿，`build` 与 `E2E regression` 同时红。

- `E2E regression` 第一条就挂：`[FAIL] 管理端创建编辑用例商品 << {'code': 403, 'msg': '无权执行「维护商品与分类」（catalog:edit），请联系店铺管理员分配权限'}`，随后 `mall_e2e.py` 拿不到商品而 `TypeError: 'NoneType' object is not subscriptable`。
- `build` 的 `MallAccessTest.adminTokenCanAccessAdminApi`：`Status expected:<200> but was:<403>`。

同一个根因：**干净库上的初始管理员 `super_admin = 0`**，于是管理端所有接口 403。

## 错在哪

`V67__rbac.sql` 里那句 `UPDATE sys_user SET super_admin = 1` 只覆盖**迁移执行那一刻已存在**的行。而全新库里 `sys_user` 是空的——账号是**应用启动之后**才由两条路径建出来的：

| 建号路径 | 场景 | 修复前 |
| --- | --- | --- |
| `AdminInitializer`（`ApplicationRunner`） | 平台首个 `admin` | 拿到列默认值 `0` |
| `TenantService.createAdmin` | 新店 owner | 拿到列默认值 `0`（连给自己授权的权限都没有＝死锁） |

本机一直绿，是因为本地那个 `admin`（created_at `2027-01-01 17:53:40`）早于 `V67`（installed `2027-01-02 09:56:59`），被迁移顺手置成了 1——**「本地绿」把干净库路径整个遮住了**。

## 改了什么

- `SysUser` 新增 `superAdmin` 字段（带注释说明干净库路径）。
- `AdminInitializer.run` / `TenantService.createAdmin` 建号时**显式 `setSuperAdmin(1)`**。
- `AdminInitializerTest` / `TenantServiceTest` 各加一条断言守门。
- `MallAccessTest.adminTokenCanAccessAdminApi` 不再硬编码 `userId = 1`：改为查库取 `username = 'admin'` 的实际 id，并断言 `super_admin = 1`（M91 之后这条令牌还要过权限点校验，判定依据就是库里那条账号是不是超管）。

## 验收

- 干净库路径复验：`mysqldump` 备份 → `delete from sys_user_role / sys_user` → `./scripts/dev.sh rebuild app` → 日志「已创建初始管理员」→ 新账号 `super_admin = 1`（同路径修复前必然是 0，CI 的 403 即反证）。
- 干净库上第 65 套 `scripts/rbac_e2e.py` **92/92**、第 1 套 `scripts/mall_e2e.py` **89/89**（后者正是 CI 挂点）。
- 全量 `mvn -B clean verify` **BUILD SUCCESS**，后端 **2302** 例全绿，覆盖率门槛不变（行 ≥70% / 分支 ≥55%）。
- 定向 `-Dtest='MallAccessTest'`：**7/7**。
- 全量回归 `bash scripts/ci-e2e.sh`（自管启停 + 清卷，即干净库）：**65 套全绿、4853 项 0 失败**，跑完复位演示数据；随后重建出的 `admin` 是 `id=1 / super_admin=1`。
- CI：`build` 先由红转绿（run `53239116565`），该 run 的 `E2E regression` 红在**拉镜像**（`docker.io/library/mysql:8.4` 返回 `502 Bad Gateway`，基础设施问题）；重推后再一次 run `53242357391`（head `3e0fe9b`）**五个 job 全绿**——`build` / `E2E regression` / `Frontend (admin-ui / app-ui / docs-site)`，配套 `Release`（`53242357394`）已建出 v0.88.1 的 Release 页。

## 升级注意

- **存量库不受影响**：老账号由 `V67` 统一置超管，本补丁只补「干净库 / 新店首建账号」这条路径。
- 若你已经在 v0.88.0 上跑过全新库并卡在 403：执行 `UPDATE sys_user SET super_admin = 1 WHERE username = 'admin'`（或直接升到 v0.88.1 后重建一次应用即可）。

## 版本号

父 pom、9 个子模块 pom、两个前端 `package.json` 共 12 处 → `0.88.1`；schema 仍到 `V67`（本补丁不新增迁移）。
