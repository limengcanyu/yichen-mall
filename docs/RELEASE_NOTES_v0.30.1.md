# 易宸商城 YiChen Mall v0.30.1

> 维护版本（patch）：**不加功能、不动数据库、不改接口**，只收掉 CI 的红与依赖噪音。

## 1. 修复 CI 上偶发失败的签到回归（真 bug，不是 flaky 甩锅）

`sign_in_e2e.py` 在 CI 上偶发挂在「未签会员 nextPoints 等于基础积分」一条。根因不是断言写错，而是**测试会员注册失败**：

```python
phone = f"138{TAG[-6:]}{random.randint(100, 999)}"[:11]
```

3 + 6 + 3 = 12 位，截断成 11 位时把随机数末位截掉了，实际只有 `random.randint(100,999)` 的**十位、百位**参与拼接 —— 90 种后缀。签到脚本一轮要注册 8 个会员，撞号概率约 **27%**；撞中的那个会员拿不到 token，面板返回 `{}`，断言就挂了。

修法：`138` + TAG 末 6 位 + **进程内自增序号**（正好 11 位，脚本内绝对唯一）。

```python
_PHONE_SEQ = 0

def new_member(prefix):
    global _PHONE_SEQ
    _PHONE_SEQ += 1
    phone = f"138{TAG[-6:]}{_PHONE_SEQ:02d}"[:11]
```

同样写法的另两套脚本（`points_e2e.py`、`comment_reward_e2e.py`）一并修掉，并给签到脚本补了一条「未签会员注册成功」断言 —— 以后再撞号，报错直接指到注册而不是指到积分断言。

- 签到回归 **77 → 78 项**，二十套合计 **1197 → 1198 项**
- 本地三套复跑：签到 78/78、积分 73/73、评价激励 61/61

## 2. 依赖前进一代

| 依赖 | 变化 | 验证 |
|---|---|---|
| `typescript`（管理端 + H5） | 5.9.3 → **6.0.3** | 两端 lint + vitest（214 / 256）+ `vue-tsc --noEmit` build 全绿 |
| `actions/setup-node`（ci / docs） | v5 → **v7** | Docs workflow 绿；CI 三个前端 job 绿 |

TS 6 能升的前提是 `typescript-eslint@8.77` 的 peer 是 `>=4.8.4 <6.1.0` —— 6.x 在范围内，7.x 超出。

## 3. dependabot 从「每周一红一片」到「只提能合的」

开放 PR 从 10 个降到 4 个，且剩下的 4 个（swagger-annotations 2.2.56、compiler 3.16.0、jacoco 0.8.16、spotless 3.12.0）版本**其实早已在 `pom.xml` 里**，属分支落后的旧 PR，下一轮 schedule 会自动关闭。

新增的 `ignore` 规则（都写在 `.github/dependabot.yml` 注释里，带理由）：

| 生态 | 忽略 | 为什么 |
|---|---|---|
| maven | `org.springframework.boot:* >=4` | Boot 4 是配套迁移（Jackson / Actuator / Jakarta 细节），必须连 springdoc 一起动 |
| maven | `org.springdoc:* >=3` | springdoc 3 只支持 Boot 4 |
| maven | `com.puppycrawl.tools:checkstyle >=10` | 规则引擎换代，现有 `config/checkstyle/checkstyle.xml` 要重写 |
| maven | `io.minio:minio >=8.6` | 见下 |
| npm | `typescript >=7` | 超出 typescript-eslint 的 peer 上限（`<6.1.0`） |
| npm | `vue-router >=5` | 破坏性 API 变更，要单独迁移 |

**minio 这条值得单说**：试升 8.6.0 后 framework 直接编译失败 ——

```
cannot access okhttp3.HttpUrl
  class file for okhttp3.HttpUrl not found
```

minio 8.6 起依赖 okhttp 5，而 okhttp 5.x 的 `com.squareup.okhttp3:okhttp` artifact 是 **KMP 空壳**（jar 里只有 `MANIFEST.MF` 和一个 `kotlin-project-structure-metadata.json`），真正的类在 `okhttp-jvm` 里。要升它必须显式补 `okhttp-jvm` 依赖并且跑真实 S3 端到端验证，不适合让机器人每周围着提 PR。已回退并 `ignore >=8.6.0`。

## 升级说明

- **无数据库迁移**，schema 仍停在 `V29`
- 无接口变更、无业务逻辑变更，后端 **818 单测**，管理端 **214** / H5 **256** / e2e **20 套 1198 项**
- 前端依赖变了（`typescript`），拉代码后请重新 `npm ci`；本地栈照旧 `./scripts/dev.sh start`

## 已知待办（不排期）

- minio 8.6+ / 9.x：需补 `okhttp-jvm` + 真实 S3 验证
- Boot 4 / springdoc 3 / checkstyle 10 / TS 7 / vue-router 5：大版本迁移，各需独立立项
- 微信 / 支付宝真实渠道（缺商户资质）、demo 云部署（缺账号）
