# 后端应用多阶段构建：Maven 编译 → JRE 运行
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build
COPY . .
RUN mvn -B -DskipTests package

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /build/yichen-mall-server/target/yichen-mall-server-*.jar /app/yichen-mall-server.jar
EXPOSE 8081
ENTRYPOINT ["java", "-jar", "/app/yichen-mall-server.jar"]
