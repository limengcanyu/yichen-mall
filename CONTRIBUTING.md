# 参与贡献易宸

感谢你愿意为易宸添一颗星。这里没有复杂的流程，只有几条让协作更顺畅的约定。

## 开发环境

- JDK 17+（编译目标 17）、Maven 3.8+
- Node 18+（仅前端开发需要）
- Docker + Docker Compose v2（启停统一走 compose，无需本地装 MySQL/Redis）

```bash
npm install                             # 首次：安装根目录 husky / lint-staged 钩子（重要）
./scripts/dev.sh start                  # 先起全套：MySQL/Redis/S3/后端/管理后台/买家前台
mvn -B clean verify                     # 后端全量构建 + 单测 + Spotless + Checkstyle（单测要连库）
./scripts/dev.sh rebuild app            # 改完后端代码后重建该服务

# 只调前端样式时用 vite 热更新（/api 代理到 compose 的 8081）
cd yichen-mall-admin-ui && npm install && npm run dev   # :5174
cd yichen-mall-app-ui && npm install && npm run dev     # :5175
```

## 代码规范检查

项目已接入自动化规范工具，**提交时 pre-commit 会自动对暂存文件执行格式化与 lint**：

- **后端**：`mvn spotless:apply` 格式化；`mvn verify` 自动跑 Spotless + Checkstyle（规则见 `config/checkstyle/checkstyle.xml`）
- **前端**：各 UI 目录运行 `npm run lint` / `npm run lint:fix` / `npm run format`
- 首次克隆务必在仓库根 `npm install` 以安装 git 钩子；钩子脚本位于 `scripts/hooks/`
- 若提交被钩子拦截，按提示修复后重新 `git add` 再提交即可

## 提交规范

提交信息使用 [Conventional Commits](https://www.conventionalcommits.org/zh-hans/)：

```
feat: 新增支付渠道抽象
fix: 修复订单状态机非法流转
docs: 补充部署文档
test: 增加回归测试断言
chore: 升级依赖版本
```

## 分支与 PR

1. 从 `main` 拉出 `feature/xxx`、`fix/xxx` 分支
2. 一个 PR 只做一件事，描述清楚「为什么改」和「怎么验证」
3. PR 提交前确保：
   - `mvn -B clean verify` 通过
   - 涉及 API/结构/约定变更时，同步更新 `AGENTS.md` 与 `docs/ai/` 对应文档
   - 涉及核心域（订单状态机、库存、金额、支付）时补充单测
   - 跑过 `scripts/functest.py`（见 README「本地开发」）
4. 代码风格：不使用 Lombok（JDK 25 兼容性考虑），手写 getter/setter；统一 `R<T>` 响应；
   `throw new BizException(...)` 表达业务错误；金额一律 `BigDecimal`

## Issue

- Bug 报告请附：复现步骤、期望行为、实际行为、版本/环境信息
- 功能建议请说明：使用场景、为什么现有能力不够、你设想的最小实现
- 使用问题先查 [文档站](docs-site/guide/faq.md)

## 行为准则

友善、具体、就事论事。维护者保留关闭跑题或重复 issue 的权利。

## 许可证

提交即表示你同意贡献内容以 Apache-2.0 许可证发布。
