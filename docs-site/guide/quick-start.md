# 快速开始

## 一键体验（推荐）

```bash
git clone https://github.com/limengcanyu/yichen-mall.git
cd yichen-mall
docker compose up -d --build
```

等待镜像构建与依赖下载完成后：

| 地址 | 用途 |
|------|------|
| http://localhost:8083 | 买家前台 H5（Vue 3 + Vant 4） |
| http://localhost:8082 | 管理后台（Vue 3 + Element Plus） |
| http://localhost:8081/api/ping | 后端探活接口 |
| http://localhost:8081/swagger-ui.html | 交互式 API 文档（Swagger UI，可在线调试全部接口） |
| http://localhost:8081/v3/api-docs | OpenAPI 3 描述（JSON） |
| http://localhost:9001 | S3 控制台（RustFS，商品图片） |
| 127.0.0.1:13306 | MySQL（首次启动自动建表 + 导入演示数据） |
| 127.0.0.1:16380 | Redis |

初次启动会自动创建管理员账号 `admin / yichen123`（**本地开发默认值，生产环境务必修改**）。

日常启停统一走 `scripts/dev.sh`（内部就是 docker compose，没有第二套流程）：

```bash
./scripts/dev.sh start        # 构建并启动
./scripts/dev.sh status       # 容器状态 + 端口探活
./scripts/dev.sh logs app     # 跟日志（web / app-ui / mysql / redis / s3）
./scripts/dev.sh stop         # 停止，数据保留
./scripts/dev.sh clean        # 清空数据卷（只删不启动，慎用）
./scripts/dev.sh reset        # 清空并重新初始化（数据库彻底重来，会丢数据）
./scripts/dev.sh demo         # 复位商品种子（回归留下的测试商品会下架）
./scripts/demo-seed.sh        # 演示态一键播种：会员/地址/订单/售后/评价/券/收藏/签到/子店
```

表结构由 **Flyway** 在应用启动时自动迁移，改表只需新增 `V2__xxx.sql` 后 `./scripts/dev.sh rebuild app`，
不用清库。`scripts/demo_data.sql` 只是商品种子，商品表为空时首次 `start` 会自动导入；
想要「点开每个页面都有内容」的演示态（会员、11 张状态齐全的订单、3 张售后、评价、券、收藏、签到、子店），
跑 `./scripts/demo-seed.sh`——它走真实接口造数，按订单状态幂等补齐，可重复执行。

进入后台后建议按这个顺序体验：
1. 分类管理 → 新建一个「数码」顶级分类及其子分类「手机」
2. 商品管理 → 新增商品（填名称、选分类、添加 SKU 规格/价格/库存）→ 上传主图 → 上架
3. 用 API 模拟买家：登录、加购、下单、支付、发货、确认收货
4. 回到订单管理查看状态变化与明细快照

## 开发调试（可选）

正常开发不需要离开容器——改完代码执行 `./scripts/dev.sh rebuild app` 即可。

需要断点调试后端时，在 IDE 里跑 `MallApplication`，把连接指向容器内的中间件：

```bash
docker compose up -d mysql redis s3   # 只起依赖
# application.yml 默认 127.0.0.1:3306 / 6380，本地调试请覆盖：
export SPRING_DATASOURCE_URL='jdbc:mysql://127.0.0.1:13306/yichen_mall?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true'
export SPRING_DATA_REDIS_PORT=16380
```

前端要热更新时，同样让 vite 代理到容器内的 8081：

```bash
cd yichen-mall-admin-ui && npm install && npm run dev   # http://localhost:5174
cd yichen-mall-app-ui   && npm install && npm run dev   # http://localhost:5175
```

## 功能回归

两条线：早期手工全链路脚本，与 CI 同款的整套回归。

早期脚本 `functest.py` 覆盖 M0~M3 共 40 项断言（探活、认证、分类、商品、购物车、订单状态机、库存对账、支付与回调），适合排查基础设施问题：

```bash
export YICHEN_ADMIN_PASSWORD=yichen123   # 与实际管理员密码一致
python3 scripts/functest.py
```

库存对账通过 `docker exec` 实查数据库；docker 不可用时自动跳过该项。默认查 Compose 栈的
`yichen-mall-mysql-1`，若换过项目名/容器名则 `export YICHEN_MYSQL_CONTAINER=<你的容器名>`。

### 一键跑全部回归（CI 同款，34 套 / 2280 项断言）

```bash
bash scripts/ci-e2e.sh
```

脚本自动以最小服务集（mysql / redis / s3 / app）启动，依次跑完 34 套回归：商城、会员、评价、支付并发、售后退款、售后 v2、优惠券、订单中心、收藏足迹、物流轨迹、退货轨迹、运费规则、满减活动、评价运营、售后原因、限时折扣、会员积分、评价激励、签到、积分兑券、支付对账、运营看板、退货物流、多租户、多店铺入口、跨店看板、店铺生命周期、店铺隔离、商品批量维护、售后批量、订单批量发货、库存补货、采购到货、供应商与拆单、采购到货质检。

任一失败即返回非 0 并 dump 容器日志，最后复位演示数据并清理数据卷；本地跑完如需继续开发，再 `./scripts/dev.sh start` 恢复六服务全栈。该流程已接入 GitHub Actions 的 `E2E regression` job，与单测 job 并行。

### 单元测试与覆盖率门槛

```bash
mvn -B clean verify                          # 1330 项后端单测 + JaCoCo 门禁
cd yichen-mall-admin-ui && npx vitest run     # 341 项
cd yichen-mall-app-ui   && npx vitest run     # 291 项
```

`verify` 阶段带 JaCoCo `check`：逐模块行覆盖 ≥70%、分支 ≥55%，不达标构建直接失败（当前整体行 85.7% / 分支 72.3%）。

> `clean` 不能省：`jacoco.exec` 默认追加写，不带 `clean` 会残留上一轮数据造成假绿。

### 压测

```bash
bash scripts/load/run.sh      # 隔离环境：独立库 + 独立 Redis db + 独立容器，不碰演示数据
```

四场景基线（分类树 / 首页热销 / 商品详情 / 下单链路）见 `docs/性能基线_2026-12-24.md`（上一版 `docs/性能基线_2026-12-22.md` 保留作对比）。
