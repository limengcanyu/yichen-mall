# 部署指南

## Docker Compose（demo / 本地）

```bash
cd yichen-mall
docker compose up -d --build
```

编排的四个服务：

| 服务 | 容器内 | 宿主机 | 说明 |
|------|--------|--------|------|
| web | nginx:80 | 127.0.0.1:8082 | 托管前端构建产物，反代 `/api` 到 app |
| app | Spring Boot:8081 | 127.0.0.1:8081 | 后端 API |
| mysql | MySQL 8:3306 | 127.0.0.1:13306 | 数据卷 `mysql-data`，初始化脚本自动执行 |
| redis | Redis 7:6379 | 127.0.0.1:16380 | 数据卷 `redis-data`，AOF 持久化 |

常用命令：

```bash
docker compose ps                 # 查看状态
docker compose logs -f app        # 追踪后端日志
docker compose down               # 停止（保留数据卷）
docker compose down -v            # 停止并删除数据卷（清空数据）
```

## 生产环境注意

demo 编排为了开箱即用做了妥协，上生产前**必须**处理：

1. **数据库与缓存密码**：当前 MySQL/Redis 为空密码；设置密码后同步修改
   `docker-compose.yml` 中 `SPRING_DATASOURCE_PASSWORD` 及 Redis 连接配置
2. **网络绑定**： compose 中所有端口绑 `127.0.0.1`；如需外部访问，显式改绑并加防火墙/安全组
3. **JWT 密钥**：通过环境变量 `JWT_SECRET` 覆盖（默认密钥仅供开发）
4. **管理员初始密码**：当前首次启动自动创建 `admin / yichen123`，生产请在首次登录后立即修改，
   或调整 `AdminInitializer` 的默认值
5. **支付渠道**：当前只有模拟支付可用，微信/支付宝是占位实现（调用会提示「尚未接入」）
6. **HTTPS**：Nginx 配置位于 `docker/nginx.conf`，生产请补 TLS 证书与 HSTS

## 从源码构建镜像

```bash
docker compose build              # yichen-app + yichen-web
docker images | grep yichen       # 查看镜像
```

- `Dockerfile`：Maven 多阶段构建后端，最终镜像仅含 JRE + 可执行 jar
- `Dockerfile.web`：Node 构建前端 → Nginx 静态托管，`npm ci` 依赖 `package-lock.json`
