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
./scripts/dev.sh demo         # 复位演示数据（回归留下的测试商品会下架）
```

表结构由 **Flyway** 在应用启动时自动迁移，改表只需新增 `V2__xxx.sql` 后 `./scripts/dev.sh rebuild app`，
不用清库。`scripts/demo_data.sql` 只是演示数据，商品表为空时首次 `start` 会自动导入。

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

```bash
export YICHEN_ADMIN_PASSWORD=yichen123   # 与实际管理员密码一致
python3 scripts/functest.py
```

早期全链路脚本 `functest.py` 覆盖 M0~M3 共 **40 项断言**（探活、认证、分类、商品、购物车、订单状态机、库存对账、支付与回调），可手工回归；
CI 自动跑的是下面四套 e2e，共 **128 项断言**（商城 41 / 会员 24 / 评价 40 / 支付并发 23）；后端单测 **236 项**（31 个测试类），管理端 **18 项**、H5 **18 项** vitest 纯函数单测（`npm run test`）。
库存对账通过 `docker exec` 实查数据库；docker 不可用时自动跳过该项。默认查 Compose 栈的
`yichen-mall-mysql-1`，若换过项目名/容器名则 `export YICHEN_MYSQL_CONTAINER=<你的容器名>`。
脚本每次运行会先清空购物车，可重复执行。

买家前台链路（游客会话 → 公开浏览 → 加购 → 下单 → 支付）回归：

```bash
python3 scripts/mall_e2e.py      # 32 项断言
```

会员体系链路（注册/登录 → 游客资产迁移 → 地址簿 → 角色隔离 → 收货快照）回归：

```bash
python3 scripts/member_e2e.py    # 24 项断言，手机号随机可重复运行
```

评价链路（提交评价 → 展示与评分汇总 → 后台审核/回复 → 商品卡片评分回写）回归：

```bash
export YICHEN_ADMIN_PASSWORD=yichen123   # 与实际管理员密码一致
python3 scripts/comment_e2e.py
```

脚本覆盖未登录 401、未完成订单/越权/重复评价被拒、评分越界校验、带图上传、公开列表与评分汇总、后台隐藏后前台与聚合同步、商家回复、游客越权 403。运行前建议先 `./scripts/dev.sh demo` 复位演示数据，以便有一笔已完成订单可供评价。

支付确认并发幂等（`SELECT ... FOR UPDATE` 行锁，8 线程同时确认同一支付单）回归：

```bash
export YICHEN_ADMIN_PASSWORD=yichen123
python3 scripts/payment_concurrency_e2e.py   # 14 项断言，需 docker CLI 查 locked_stock
```

验证并发确认全部幂等成功、订单/支付单状态正确、`locked_stock` 恰好回落 1（无重复扣减）。运行后建议 `./scripts/dev.sh demo` 复位。

以上脚本均需后端 8081 已启动（`./scripts/dev.sh start`），首次启动会自动导入演示分类与商品。

### 一键跑全部回归（CI 同款）

```bash
bash scripts/ci-e2e.sh
```

该脚本是 CI 与本地共用的入口：自动以最小服务集（mysql / redis / s3 / app）启动，依次跑完上面
四套回归（19 + 24 + 40 + 14 项），任一失败即返回非 0 并 dump 容器日志，最后复位演示数据并清理数据卷。
本地跑完如需继续开发，再执行 `./scripts/dev.sh start` 恢复六服务全栈。
这段流程已经接入 GitHub Actions 的 `e2e` job，每次 push / PR 自动执行，与单测 job 并行。
