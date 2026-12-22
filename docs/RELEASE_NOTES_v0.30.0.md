# 易宸商城 YiChen Mall v0.30.0

发布日期：2026-12-22 · Tag：`v0.30.0`

本版不加任何业务功能，只把「测试覆盖率」从口头约定变成构建约束：补测到九模块全部达标，再把门槛写进 `mvn verify`，以后谁把覆盖率改下去，CI 直接红。

## 1. 覆盖率从 75.9% 到 86.6%

口径：`mvn clean verify` 后 9 个 `target/site/jacoco/jacoco.csv` 汇总，**排除 `entity` / `dto` / `enums` 数据载体**（按包路径排除，改类名绕不过去）。

| 模块 | 行（前 → 后） | 分支（前 → 后） |
|------|---------------|-----------------|
| product | 66.8% → **95.8%** | 56.6% → **76.4%** |
| payment | 70.6% → **88.3%** | 54.8% → **73.8%** |
| trade | 81.1% → 81.1% | 65.9% → 65.9% |
| comment | 90.2% → 90.2% | 78.7% → 78.7% |
| common | 55.6% → **90.5%** | 62.5% → **100%** |
| framework | 59.6% → **89.9%** | 43.9% → **74.3%** |
| member | 53.7% → **98.8%** | 46.8% → **88.3%** |
| system | 56.0% → **98.9%** | 66.1% → **90.3%** |
| server | 93.5% → 93.5% | 74.6% → 74.6% |
| **整体** | **75.9% → 86.6%** | **65.4% → 70.7%** |

后端单测 **623 → 818**（78 个测试类），新增 28 个测试文件、扩展 5 个。

## 2. 门槛写进构建（M37-4）

父 `pom.xml` 的 JaCoCo 增加 `check` execution：

```xml
<execution>
    <id>check</id>
    <phase>verify</phase>
    <goals><goal>check</goal></goals>
    <configuration>
        <haltOnFailure>true</haltOnFailure>   <!-- 不达标直接构建失败 -->
        <!-- BUNDLE：LINE 0.70 / BRANCH 0.55，excludes: entity/dto/enums + jsqlparser -->
    </configuration>
</execution>
```

- **逐模块生效**（`BUNDLE` 是模块级 bundle），不是只看整体——这样没人能靠一个模块的高覆盖率掩盖另一个模块的空测。
- CI 的 `build` job 直接 `mvn clean verify`，门槛自动继承，**workflow 一行没改**。
- 反向验证过一次：临时移走 trade 的 12 个 service 测试后构建输出
  `Rule violated for bundle yichen-mall-trade: lines covered ratio is 0.04, but expected minimum is 0.70` → `BUILD FAILURE`，随后还原。
- 注意一个坑：JaCoCo 的 `jacoco.exec` 默认**追加**写入，`mvn verify` 不带 `clean` 时上一轮的执行数据会残留、造成假绿；判定覆盖率请一律用 `clean verify`（CI 与本地约定一致）。

## 3. 补测时顺带修掉的两处真实缺陷

补测不是只写断言，碰到两处会伤用户的问题一并修了：

- **上传接口漏传文件时 500**：`FileController` / `UserFileController` 的 `file` 参数原来必填，但缺参数时落到 NPE 兜底「系统繁忙」；改为 `required=false` + 判空抛业务错误「请选择要上传的图片」（`code=400`），并且**不消耗上传节流配额**——用户误点不该被限流。
- **存储类型显式空串时启动失败**：`yichen.mall.storage.type=`（写了 key 但值为空）原来不走 `local` 兜底，容器启动直接挂；`StorageConfig` 与静态资源映射统一按 `isBlank` 视作 `local`。

## 4. 测试范式（可复用）

- **Controller 层**：`MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler())`，不启动 Spring 上下文、不连库，单套件 <1s；断言落 `jsonPath("$.code")`（业务错误是 HTTP 200 + `code`，不是状态码）。
- **配置装配**：`ApplicationContextRunner` 覆盖 `@ConditionalOnProperty` 分支，不需要真起容器。
- **Service 层**：直接 mock Mapper；`LoginContext.set(new LoginContext.LoginUser(id, account, role))` 造登录态，`@AfterEach` 清空。

## 5. 升级说明

- 无数据库变更（schema 停在 **V29**），无接口变更、无业务逻辑变更；升级只需 `./scripts/dev.sh rebuild app`（版本号取自 pom）。
- 本地跑全量必须 `mvn clean verify`（先 `./scripts/dev.sh start`，两个 `@SpringBootTest` 要连库），否则可能被上轮 `jacoco.exec` 的残留数据误导。
- 前端管理端 214 / H5 256 测试、e2e 20 套 1197 项均未变，本版无需重跑前端构建。

## 6. 已知可优化项

- `trade` 分支覆盖 65.9%、`server` 74.6%，是当前最弱的两个模块（不影响门槛，但没有余量可挥霍）。
- 覆盖率门槛只约束「行/分支」，不含 mutation testing；也没接 e2e 插桩（e2e 走真实 HTTP，不产生 exec）。
- 两笔 dependabot 的 typescript 升级 PR 因 `typescript-eslint` peer 冲突仍挂着，待单独处理。
