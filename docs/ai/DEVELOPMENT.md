# DEVELOPMENT.md — 开发规范与注意事项

## 环境要求

- JDK 17+（本机 25，编译目标 17）、Maven 3.9+、Docker（含 compose v2）
- 启停统一走 Docker Compose，`scripts/dev.sh` 是薄封装，不直接跑 java / vite：

| 服务 | 宿主机地址 | 说明 |
|------|-----------|------|
| mysql | 127.0.0.1:13306 | 库 yichen_mall，root 空密码（仅绑回环）；表结构由 Flyway 启动时迁移，演示数据首启播种 |
| redis | 127.0.0.1:16380 | 容器内 6379 |
| s3 | 127.0.0.1:9000 / 9001 | RustFS，控制台 9001 |
| app | 127.0.0.1:8081 | 后端；web 8082、app-ui 8083 |

⚠️ 8080 端口与容器 yichen-postgres / yichen-redis / 库 yichen_erp 属于另一个项目 yichen-erp-admin，**不要动**。易宸应用固定端口 **8081**。

## 常用命令

```bash
./scripts/dev.sh start                  # 构建并启动全部服务
./scripts/dev.sh rebuild app            # 改完后端代码重建并重启
./scripts/dev.sh logs app               # 跟日志
./scripts/dev.sh status                 # 容器状态 + 端口探活
./scripts/dev.sh stop                   # 停止（数据保留）

mvn -B clean verify                     # 全量构建+测试（改 pom 后必须 clean）
curl http://localhost:8081/api/ping     # 探活（公开接口）
```

`mvn verify` 里有两个 `@SpringBootTest` 会连真实 MySQL/Redis，所以**跑之前先 `./scripts/dev.sh start`**。
单测通过 `application-test.yml`（surefire 激活 `test` profile）自动指向 compose 的 **13306/16380**；
CI 里 services 监听 3306/6380，由 workflow 的 `MYSQL_PORT`/`REDIS_PORT` 环境变量覆盖。

IDE 里断点调试后端时，先 `docker compose up -d mysql redis s3`，再覆盖连接：
`SPRING_DATASOURCE_URL=jdbc:mysql://127.0.0.1:13306/yichen_mall?...`、`SPRING_DATA_REDIS_PORT=16380`。

## 代码规范

### 自动化工具链（已接入，提交前自动跑）

| 端 | 工具 | 何时触发 | 配置 |
|----|------|----------|------|
| 后端 | Spotless | `mvn verify`（validate 阶段）自动 check；`mvn spotless:apply` 手动格式化 | root `pom.xml`，仅尾随空格 + 末尾换行（刻意不用 google-java-format，避免 JDK 25 兼容问题与大 diff） |
| 后端 | Checkstyle | `mvn verify`（verify 阶段）自动 check | `config/checkstyle/checkstyle.xml`，命名/import/结构/空白，不强制 Javadoc 与行长度 |
| 前端 | ESLint 10 + vue-tsc 3 + vitest 5（Vite 8） | `npm run lint`、`npm run test`、`npm run build`（含 `vue-tsc --noEmit`）/ pre-commit | 两个 UI 各自 `eslint.config.js`（flat config，vue + typescript-eslint）与 `vitest.config.ts`（node 环境，`src/**/*.spec.ts`）；CI 的 frontend job 会跑 lint、test 与 build |
| 后端 | OpenAPI 注解 | `@Tag` / `@Operation` / `@Schema` | 新增或改接口时同步补；参考 `StockLogController`、`SkuStockRequest`；依赖由父 pom 以 `provided` 引入 |
| 前端 | Prettier 3 | `npm run format` / pre-commit | 两个 UI 各自 `.prettierrc.json`（无分号、单引号、2 空格、100 列） |
| 仓库 | husky + lint-staged | `git commit` 时 pre-commit 自动跑 | 根 `package.json` + `.husky/pre-commit` + `scripts/hooks/`，只处理暂存文件 |
| 前端 | Element Plus 按需引入 | 写 `<el-*>` 标签或 `v-loading` 时无需 import（`unplugin-vue-components` + `ElementPlusResolver({ directives: true })` 自动注册并注入样式）；`src/components.d.ts` 自动生成、需入库 | 管理端 `vite.config.ts`；函数式 API（`ElMessage`/`ElMessageBox`）样式在 `src/main.ts` 显式引入；中文 locale 由 `App.vue` 的 `<el-config-provider :locale="zhCn">` 下发 |

**新克隆后先 `npm install`（根目录）安装 husky 钩子**，否则 pre-commit 不生效。

注意：`semi: false` 下 Vue 模板内联事件（`@...="..."`)不要写多条语句，Prettier 拆行会丢分号导致编译失败——封装成 script 方法调用。

### 手写约定

1. **统一响应**：Controller 一律返回 `R<T>`；分页返回 `R<PageResult<T>>`
2. **业务异常**：`throw new BizException("...")` 或 `BizException(ResultCode.XXX)`，禁止 Controller 里 try-catch 拼错误响应
3. **参数校验**：DTO 用 jakarta.validation（@NotBlank/@NotNull/@Min…），Controller 参数加 `@Valid`；嵌套对象（如 SKU 列表）加 `@Valid` 于字段
4. **实体**：`@TableName` + `@TableId(type = IdType.AUTO)` + `@TableLogic`（deleted 字段）；不用 Lombok，手写 getter/setter
5. **查询**：优先 LambdaQueryWrapper；分页用 MP 的 Page + PaginationInnerInterceptor
6. **事务**：多表写操作 Service 方法加 `@Transactional`
7. **金额**：一律 `BigDecimal`（DECIMAL 10,2），禁止 double/float
8. **Mapper 扫描**：`@MapperScan("com.yichen.mall.**.mapper")`（MybatisPlusConfig），新 Mapper 放对应包即可
9. **公开接口**：新免登录接口记得在 `WebMvcConfig` excludePathPatterns 放行
10. **注释**：类级 Javadoc 说明职责；公共方法说明用途与异常

## 测试规范

- 单测用 spring-boot-starter-test + MockMvc（参考 `PingControllerTest`）；纯逻辑单测用 Mockito（参考 `CommentServiceTest`，注意 MP 的 LambdaQueryWrapper 需 `@BeforeAll` 用 `TableInfoHelper.initTableInfo` 初始化实体元数据）
- `mvn verify` 共 247 个单测：其中两个 `@SpringBootTest`（`PingControllerTest`/`MallAccessTest`）**要连真实 MySQL/Redis**，跑之前先 `./scripts/dev.sh start`；其余为纯逻辑单测不依赖中间件。CI 分三个并行 job：`build` 用 services 起 MySQL/Redis 后跑 `mvn verify`（建表由 Flyway 在测试上下文启动时完成），`E2E regression` 用 Docker Compose 起全栈跑四套回归，`frontend` 对 3 个前端工程做 npm ci + 生产依赖审计 + lint + vitest（文档站无 lint/test 跳过）+ build
- 可观测性：后端开启 Actuator，暴露 `/actuator/health`、`/actuator/info`（构建版本）、`/actuator/metrics`；集成测试里 `PingControllerTest` 会断言 health/info。demo 环境端点无鉴权，生产部署需限制访问
- 新增业务表必须带 `tenant_id`：`TenantLineInnerInterceptor` 会给所有 SQL 追加 `tenant_id = ?`，漏列会在运行期报 unknown column；实体显式 setTenantId 时插件会自动跳过该列，不会重复
- 游客 `clientId`、登录限流等安全单测不要打真实 Redis（用 Mockito mock `StringRedisTemplate`/`ValueOperations`），否则会污染本机 Redis 数据
- 需要隔离数据库的单测优先用 Mockito；真库集成测试标注前置条件，或走 Testcontainers（后续引入）
- 核心域（订单状态机、库存扣减、金额计算、评价汇总）必须有单测，目标覆盖率 ≥60%
- 功能验收脚本（均需先 start）：
  - `scripts/functest.py`（40 项断言，M0~M3 全链路 + docker 实查库存对账）
  - `scripts/mall_e2e.py`（25 项，游客浏览→下单→支付）、`scripts/member_e2e.py`（24 项，会员注册→地址→下单）、`scripts/comment_e2e.py`（40 项，评价全链路）、`scripts/payment_concurrency_e2e.py`（18 项，并发支付幂等）
  - **前端单测**：`npm run test`（vitest）只覆盖 `src/utils/*.ts` 里的纯逻辑（金额格式化、订单状态映射、JWT 过期判断），共 48 项（管理端 21 + H5 27）；`*.spec.ts` 与被测文件放同一目录。页面里出现新的分支逻辑时，先抽成 utils 再补 spec，别在 `.vue` 里写断言
  - **`scripts/ci-e2e.sh`**：CI 与本地共用的一键入口。以最小服务集（mysql/redis/s3/app，不构建前端镜像）启动，依次跑完四套 e2e，失败 dump 日志、复位演示数据并 `down -v` 清卷。GitHub Actions 的 `e2e` job 每次 push/PR 自动执行，与单测 `build` job 并行；改动交易/支付/会员/评价链路后务必确认该 job 通过
  用法：
  ```bash
  # 先启动应用（默认 8081），然后：
  export YICHEN_ADMIN_PASSWORD=<管理员密码>   # 凭据走环境变量，不写入代码
  python3 scripts/functest.py                # 可用 YICHEN_BASE_URL / YICHEN_ADMIN_USER 覆盖默认值
  bash scripts/ci-e2e.sh                     # 一键跑四套 e2e（自管启停与清卷，无需先 start）
  ```
- 临时手测才用 curl（登录拿 token → 带 token 调接口 → 校验统一响应结构）

## Git 约定

- 分支：main + feature 分支
- 提交信息：Conventional Commits（feat/fix/docs/chore/refactor/test），中文描述可接受
- 版本：SemVer，当前 v0.11.0（已发布，git tag v0.11.0）

## 踩坑记录（重要）

1. **前端版本号别硬编码**：管理端侧边栏曾写死 `v0.6.0`，连过三个版本没人发现。现在 `vite.config.ts` 读 `package.json` 注入 `__APP_VERSION__`（类型见 `src/env.d.ts`），发版只改 `package.json`；其它前端展示版本时照此处理。
2. **MyBatis-Plus 3.5.9+**：`PaginationInnerInterceptor` 移到 `mybatis-plus-jsqlparser` 模块，须单独加依赖，否则编译报"找不到符号"
3. **`-parameters` 编译参数**：自定义 parent（非 spring-boot-starter-parent）必须手动开，否则 @PathVariable/@RequestParam 反射拿不到参数名，运行时报 500 `IllegalArgumentException: Name for argument...`
4. **改 pom 必须 clean**：增量编译不会因 pom 变化重新编译源码，`-parameters` 之类配置加了没生效时先 `mvn clean verify`
5. **Lombok 暂不引入**：JDK 25 兼容性考虑， getter/setter 手写
6. **端口冲突**：本机 8080 被占用，用 8081；测试前先确认端口归属，响应结构不对时可能是别的服务在应答
7. **JDK 25 运行**：编译目标 17 没问题，但引入新三方库（尤其字节码/注解处理类）前先确认 JDK 25 兼容
8. **MySQL 8.4 建表不写 COLLATE 会踩排序规则坑**：8.4 默认 `utf8mb4_0900_ai_ci`，而早期表显式写了 `utf8mb4_unicode_ci`，跨表按 `order_no` 关联直接报 `Illegal mix of collations`（应用内用参数比较不会报，只有 SQL 里做列对列比较才炸）。新建表统一 `DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci`；`V11` 已把偏离的 4 张表收敛。另外用 `docker exec mysql -e` 手工查中文时记得加 `--default-character-set=utf8mb4`，否则看起来像乱码（其实数据是好的）。
10. **e2e/py 脚本的助手函数一律放文件前部**：`refund_v2_e2e.py` 曾把 `ship_order()` 定义在 K 段之后、却在 C 段就调用，单测与冒烟都发现不了，只有跑 e2e 才 `NameError`；新助手紧跟公共工具函数，别插在流程中间
9. **事务内抛异常会回滚之前的更新**：需要"先落中间状态再抛业务异常"时（如订单已取消 → 支付单落已关闭并拒绝），必须 `@Transactional(noRollbackFor = BizException.class)`，否则更新被回滚、状态丢失（M3 实测踩坑）
10. **回归脚本**：改代码后按需运行 `functest.py` / `mall_e2e.py` / `member_e2e.py` / `comment_e2e.py`（需先 `./scripts/dev.sh start` 并 `export YICHEN_ADMIN_PASSWORD=...`）；想一次跑全四套用 `bash scripts/ci-e2e.sh`（自管启停与清卷，跑完要重新 `dev.sh start` 才能继续开发）
11. **改已应用的 Flyway 迁移要先清历史**：迁移文件执行过一次后再改内容，Flyway 启动会因 checksum 不一致直接失败。本地处理：`DROP` 掉该迁移加的索引/列 → `DELETE FROM flyway_schema_history WHERE version='N'` → 重建 app 让它以新内容重跑。CI 每次全新卷不受影响
12. **状态流转必须用条件更新**：先 `selectById` 再 `updateById` 会整行覆盖，支付与超时关单并发时互相覆盖状态、重复回补库存。订单状态一律走 `OrderMapper.transitStatus(orderId, fromStatus, toStatus, payTime, cancelTime)`，受影响行数为 0 即放弃并抛业务异常；库存回补只在抢到流转权后执行（M2 遗留问题，2026-12-15 修复）

13. **`dev.sh rebuild web|app-ui` 后浏览器可能还在用旧 bundle**：新镜像里 assets 哈希已变，但 `index.html` 被浏览器缓存时仍引用旧文件名，页面看着「样式没生效」（M27 实测：`Comments.vue` 的 `justify-content` 改了但截图没变，浏览器里 `data-v-xxx` 与容器 CSS 里的哈希对不上）。无头截图务必 `Network.setCacheDisabled` + `Page.reload { ignoreCache: true }`；人工排查先强刷、再对比 `document.querySelector('[data-v-...]')` 的哈希。

14. **e2e 断言别用 `int(x or -1)` 兜 0**：`remaining=0`、`exchangePoints=0` 这类合法 0 会被 `or` 判成假、变成 -1，断言直接错（M35 踩到三处）。合法 0 就写 `== 0`，只在需要区分 None 时才判 `is None`。
15. **几个容易记错的返回/字段名**：`POST /api/admin/coupons` 只返回券 ID（`Long`）不是对象；`GET /api/coupons/mine` 行里持券状态叫 `userStatus`（0 未使用）、持券 ID 叫 `userCouponId`（下单也传这个名）；`POST /api/auth/login` 的令牌在 `data.accessToken`。
16. **并行改版本号会打断 docker build**：一次改 10 个子模块 pom 的 `<version>` 时，若同时触发 `docker compose build`，构建可能读到「子 pom 已是新版本、根 pom 还是旧版本」的中间态，报 `Non-resolvable parent POM`。改完再构建，或报错后重试即可，不是代码问题。

## AI 工具须知

- 根目录 `AGENTS.md` 是入口索引；`CLAUDE.md` 只做 `@AGENTS.md` 引用
- 修改项目结构/技术栈/约定/接口后，必须同步更新 AGENTS.md 与 docs/ai/ 下对应文档
- 不要擅自扩大范围（营销、分销、多商家等在不做清单；评价与会员体系已完成）
- 完整规划文档在项目内 `docs/开源电商系统规划.md`
