# 部署指南

## Docker Compose（demo / 本地）

项目只有这一套启停流程，`scripts/dev.sh` 是它的薄封装：

```bash
cd yichen-mall
./scripts/dev.sh start     # = docker compose up -d --build
./scripts/dev.sh status    # 容器状态 + 端口探活
./scripts/dev.sh stop      # 停止（容器与数据都保留）
./scripts/dev.sh down      # 移除容器与网络（数据卷保留）
./scripts/dev.sh clean     # 只删数据卷，不启动（清空数据）
./scripts/dev.sh reset     # 清空数据卷并重新初始化（等应用就绪）
./scripts/dev.sh demo      # 复位演示数据（不删卷，秒级）
```

`reset` 等价于 `clean` + `start`，`-y` 可跳过确认：

```bash
./scripts/dev.sh reset -y
```

**表结构由 Flyway 在应用启动时自动迁移**（`yichen-mall-server/src/main/resources/db/migration/`）。
所以升级版本时不需要清库：拉新代码后 `./scripts/dev.sh rebuild app`，启动日志里会打印本次执行的
`Migrating schema ... to version N`，已有数据完好保留。

`reset` 只在下面两种情况用：想彻底回到干净初始状态，或者演示数据被改乱了想重来。
`scripts/demo_data.sql` 属于演示数据而非表结构，商品表为空时 `start` 会自动播种，也可用
`./scripts/dev.sh demo` 随时复位（回归测试留下的测试商品会被下架）。

编排的服务：

| 服务 | 容器内 | 宿主机 | 说明 |
|------|--------|--------|------|
| web | nginx:80 | 127.0.0.1:8082 | 管理后台静态托管，反代 `/api` 到 app |
| app-ui | nginx:80 | 127.0.0.1:8083 | 买家前台 H5 静态托管 |
| app | Spring Boot:8081 | 127.0.0.1:8081 | 后端 API |
| mysql | MySQL 8:3306 | 127.0.0.1:13306 | 数据卷 `mysql-data`，Flyway 启动时迁移建表，首启播种演示数据 |
| redis | Redis 7:6379 | 127.0.0.1:16380 | 数据卷 `redis-data`，AOF 持久化 |
| s3 | RustFS:9000 | 127.0.0.1:9000 / 9001 | S3 兼容对象存储（默认 RustFS，可切 MinIO），数据卷 `minio-data`，9001 为控制台 |

启动顺序由健康检查保证：`mysql`/`redis` healthy → `app` 起来并通过 `/api/ping` 探活 → `web`/`app-ui` 才启动，
所以页面打开时不会遇到 502。

**运行状态怎么看**：后端自带 Actuator，本机可访问
`/actuator/health`（存活状态）、`/actuator/info`（构建版本与时间）、`/actuator/metrics`（JVM / HikariCP 指标）；
`./scripts/dev.sh status` 也会一并探活 health 并打印当前 schema 版本。
demo 环境没有给这些端点加鉴权，生产部署请限制在内网或挂上认证。

**CI 门禁**：push / PR 会并行跑 `build`（单测）、`E2E regression`（四套端到端回归）、
`frontend`（三个前端工程的构建与生产依赖审计）。开发依赖（vite / vitepress / vue-tsc 等）的公告
由 Dependabot 每周提 PR 跟进，不阻塞发布。

常用命令：

```bash
docker compose ps                 # 查看状态
docker compose logs -f app        # 追踪后端日志
docker compose down               # 停止（保留数据卷）
docker compose down -v            # 停止并删除数据卷（清空数据）
```

## 文件存储

商品图片默认存进 **RustFS**（S3 兼容对象存储），由 `yichen.mall.storage.*` 控制：

| 环境变量 | 默认值（compose） | 说明 |
|----------|-------------------|------|
| `S3_IMAGE` | `rustfs/rustfs:latest` | 对象存储镜像；切 MinIO 见下方 |
| `S3_COMMAND` | `rustfs` | 启动命令；切 MinIO 用 `server /data --console-address :9001` |
| `S3_ACCESS_KEY` / `S3_SECRET_KEY` | `yichen` / `mallminio2026` | 存储凭据，同时注入给 RustFS 与 MinIO |
| `STORAGE_TYPE` | `minio` | **取值 `minio` 表示 S3 协议**（非品牌名）；`local` 表示容器磁盘 |
| `STORAGE_ENDPOINT` | `http://s3:9000` | 后端访问对象存储的地址（容器网络内） |
| `STORAGE_PUBLIC_URL` | `http://localhost:9000` | 浏览器访问图片的基地址，对外域名/CDN 时改这里 |
| `STORAGE_BUCKET` | `yichen-mall` | 桶名，首次上传自动创建并设为公共读 |

- 上传接口：`POST /api/admin/files/upload`（multipart，仅 ADMIN），返回 `{url, originalName, size}`。
- 切回本地磁盘：设 `STORAGE_TYPE=local`，图片落容器 `/app/uploads`（挂 `upload-data` 卷），
  并由 Nginx 反代 `/uploads/` 到后端。
- **切回 MinIO**（需要 MinIO 特有功能时）：
  ```bash
  S3_IMAGE=minio/minio:latest S3_COMMAND='server /data --console-address :9001' docker compose up -d
  ```
  后端代码无需改动——`MinioFileStorage` 走的是标准 S3 协议。
- 生产建议：`STORAGE_PUBLIC_URL` 指向自己的 CDN/域名，桶策略改为仅允许特定来源访问。
- 对象存储控制台：http://localhost:9001 ，账号即 `S3_ACCESS_KEY` / `S3_SECRET_KEY`。

## 生产环境注意

demo 编排为了开箱即用做了妥协，上生产前**必须**处理：

1. **数据库与缓存密码**：当前 MySQL/Redis 为空密码；设置密码后同步修改
   `docker-compose.yml` 中 `SPRING_DATASOURCE_PASSWORD` 及 Redis 连接配置
2. **网络绑定**： compose 中所有端口绑 `127.0.0.1`；如需外部访问，显式改绑并加防火墙/安全组
3. **JWT 密钥**：通过环境变量 `JWT_SECRET` 覆盖（默认密钥仅供开发）
4. **管理员初始密码**：当前首次启动自动创建 `admin / yichen123`，生产请在首次登录后立即修改，
   或调整 `AdminInitializer` 的默认值
5. **支付渠道**：当前只有模拟支付闭环，微信/支付宝为占位实现且**暂缓接入**（需商户资质/密钥，调用会提示「尚未接入」）
6. **HTTPS**：Nginx 配置位于 `docker/nginx.conf`，生产请补 TLS 证书与 HSTS

## 从源码构建镜像

```bash
docker compose build              # 构建 app / web / app-ui 三个镜像
docker images | grep yichen-mall  # 查看镜像
```

- `Dockerfile`：Maven 多阶段构建后端，最终镜像仅含 JRE + 可执行 jar
- `Dockerfile.web`：Node 构建前端 → Nginx 静态托管，`npm ci` 依赖 `package-lock.json`
