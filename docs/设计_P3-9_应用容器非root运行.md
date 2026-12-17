# 设计：P3-9 应用容器非 root 运行

> 对应《全量体检报告_2026-12-15》P3 第 9 项（报告标「可选」）。目标：Java 应用进程不以 root 身份运行，同时不破坏 local 存储卷的写入。

## 现状

- `Dockerfile` 运行阶段直接 `ENTRYPOINT ["java", "-jar", ...]`，进程 uid=0；应用会解析上传文件、写本地磁盘（`STORAGE_TYPE=local` 时落 `/app/uploads`），是被攻击面最大的一环。
- `Dockerfile.web` / `Dockerfile.app` 基于 `nginx:alpine`：master 以 root 起（为绑 80 端口），worker 已是 `nginx` 用户，且只提供静态文件，本次不动，仅记录理由。

## 方案

1. 运行镜像安装 `gosu`，创建 `mall` 用户（uid/gid **10001**，无家目录、nologin），`chown -R mall:mall /app`。
2. 新增 `docker/entrypoint.sh`：以 root 启动时先把 `/app/uploads`（compose 的 `upload-data` 命名卷挂载点）chown 给 `mall`，再用 `gosu mall` 落地；非 root 启动时直接 exec。这样命名卷默认 root 所有也不会让 local 存储写失败。
3. 保留镜像 `USER root` 入口（只为 chown 卷），实际业务进程 uid=10001 —— 通过 `docker compose exec app id` 验收。
4. `docker-compose.yml` 的 `app` 增加 `security_opt: no-new-privileges:true`，避免 setuid 提权；不动端口、卷、healthcheck。
5. `read_only: true` 不做：JVM 需要写 `/tmp`（hsperfdata、Tomcat work dir），要额外挂 tmpfs 并逐个验证，收益低于风险，先记录为后续项。

## 验收

- `./scripts/dev.sh rebuild app` 成功，`docker compose exec app id` 输出 `uid=10001(mall)`。
- `docker compose exec app sh -c 'mkdir -p /app/uploads/probe && touch /app/uploads/probe/a && rm -rf /app/uploads/probe'` 成功（卷可写）。
- `docker compose exec app ps -o pid,user,comm -p 1` 显示 `mall`。
- 商城 e2e 32/32 通过；上传商品图、评价图正常（走 S3，不依赖本地卷）。
