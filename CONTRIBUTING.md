# 参与贡献易宸

感谢你愿意为易宸添一颗星。这里没有复杂的流程，只有几条让协作更顺畅的约定。

## 开发环境

- JDK 17+（编译目标 17）、Maven 3.8+
- Node 18+（仅前端开发需要）
- MySQL 8 + Redis 7（本地容器见下文，或使用仓库自带 docker-compose）

```bash
mvn -B clean verify                     # 后端全量构建 + 单测
cd yichen-mall-admin-ui && npm install && npm run dev   # 前端开发服务器 :5174
```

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
