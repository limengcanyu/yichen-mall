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
WORKDIR /app
COPY --from=build /build/yichen-mall-server/target/yichen-mall-server-*.jar /app/yichen-mall-server.jar
EXPOSE 8081
ENTRYPOINT ["java", "-jar", "/app/yichen-mall-server.jar"]
