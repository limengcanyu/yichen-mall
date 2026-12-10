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
| http://localhost:8082 | 管理后台（Vue 3 + Element Plus） |
| http://localhost:8081/api/ping | 后端探活接口 |
| 127.0.0.1:13306 | MySQL（初始化 SQL 自动执行） |
| 127.0.0.1:16380 | Redis |

初次启动会自动创建管理员账号 `admin / yichen123`（**本地开发默认值，生产环境务必修改**）。

进入后台后建议按这个顺序体验：
1. 分类管理 → 新建一个「数码」顶级分类及其子分类「手机」
2. 商品管理 → 新增商品（填名称、选分类、添加 SKU 规格/价格/库存）→ 上架
3. 用 API 模拟买家：登录、加购、下单、支付、发货、确认收货
4. 回到订单管理查看状态变化与明细快照

## 本地开发

### 后端

前置：JDK 17+、Maven 3.8+。数据库/缓存可用已有实例，或单独起容器：

```bash
docker run -d --name yichen-mall-mysql -p 127.0.0.1:3306:3306 \
  -e MYSQL_ALLOW_EMPTY_PASSWORD=yes -e MYSQL_DATABASE=yichen_mall \
  -v "$PWD/docker/mysql/init":/docker-entrypoint-initdb.d:ro mysql:8.4
docker run -d --name yichen-mall-redis -p 127.0.0.1:6380:6379 redis:7-alpine --appendonly yes

mvn -B clean verify
java -jar yichen-mall-server/target/yichen-mall-server-0.1.0.jar
```

后端监听 **8081**（8080 通常被其他项目占用）。配置在 `yichen-mall-server/src/main/resources/application.yml`，
支持用环境变量覆盖：`MYSQL_PASSWORD`、`JWT_SECRET` 等。

### 管理后台前端

前置：Node 18+。

```bash
cd yichen-mall-admin-ui
npm install
npm run dev       # http://localhost:5174，Vite 自动代理 /api 到 8081
```

生产构建：`npm run build`（产物在 `dist/`）。

## 功能回归

```bash
export YICHEN_ADMIN_PASSWORD=yichen123   # 与实际管理员密码一致
python3 scripts/functest.py
```

脚本覆盖 M0~M3 共 **40 项断言**：探活、认证、分类、商品、购物车、订单状态机、库存对账、支付与回调。
库存对账通过 `docker exec` 实查数据库；docker 不可用时自动跳过该项。默认查本地开发容器
`yichen-mall-mysql`，若对象是 Compose 栈则先 `export YICHEN_MYSQL_CONTAINER=yichen-mysql-1`。
脚本每次运行会先清空购物车，可重复执行。

买家前台链路（游客会话 → 公开浏览 → 加购 → 下单 → 支付）回归：

```bash
python3 scripts/mall_e2e.py      # 19 项断言
```

会员体系链路（注册/登录 → 游客资产迁移 → 地址簿 → 角色隔离 → 收货快照）回归：

```bash
python3 scripts/member_e2e.py    # 24 项断言，手机号随机可重复运行
```

两者均需后端 8081 已启动、`yichen-mall-mysql` 含演示 SKU（skuId 1/2/3）。
