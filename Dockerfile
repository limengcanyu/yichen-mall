# 后端应用多阶段构建：Maven 编译 → JRE 运行
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build
COPY . .
# 复用 Maven 本地仓库缓存（cache mount 不进镜像层）：
# 依赖只下载一次，改代码后重建从「重新拉整棵依赖树」变成秒级编译；
# 也避免弱网时每次构建都因下载超时随机失败。
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -DskipTests package

FROM eclipse-temurin:17-jre
# 非 root 运行：gosu 用于入口脚本降权（业务进程 uid=10001，不用 root 跑 JVM）
RUN apt-get update \
    && apt-get install -y --no-install-recommends gosu \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --gid 10001 mall \
    && useradd --uid 10001 --gid mall --no-create-home --shell /usr/sbin/nologin mall
WORKDIR /app
COPY --from=build /build/yichen-mall-server/target/yichen-mall-server-*.jar /app/yichen-mall-server.jar
COPY --chmod=755 docker/entrypoint.sh /usr/local/bin/entrypoint.sh
RUN mkdir -p /app/uploads && chown -R mall:mall /app
EXPOSE 8081 8091
# 入口以 root 起（仅为 chown uploads 卷），随后 gosu 降权到 mall 执行 java
ENTRYPOINT ["/usr/local/bin/entrypoint.sh", "java", "-jar", "/app/yichen-mall-server.jar"]
