# ==============================================================================
# MindForge AI Java 后端 Dockerfile
#
# 默认行为：多阶段构建，**直接从源码编译** —— `docker compose up -d --build`
# 在只有源码的新机器上也能跑通（首次构建需要能访问 Maven 仓库）。
#
# 国内服务器拉 Maven 依赖慢的话，可以改成「预构建 jar」：
#   把下面【阶段 1】整段注释掉，并把阶段 2 的
#   `COPY --from=builder ...` 换成 `COPY target/mindforge-ai-*.jar /app/app.jar`，
#   本机先执行 mvnw clean package -DskipTests 再 build。
# ==============================================================================

# ------------------------------------------------------------------------------
# 阶段 1：编译
# ------------------------------------------------------------------------------
FROM maven:3.9-eclipse-temurin-21-alpine AS builder
WORKDIR /build

# 先只复制 pom，让依赖层可以被缓存 —— 之后改代码不会重新下载全部依赖
COPY pom.xml .
RUN mvn -B -q dependency:go-offline || true

COPY src ./src
# -Dmaven.test.skip=true 连测试源码都不编译：镜像里不需要它，还能省掉测试依赖的下载
RUN mvn -B -q clean package -Dmaven.test.skip=true


# ------------------------------------------------------------------------------
# 阶段 2：运行时
# ------------------------------------------------------------------------------
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

RUN apk add --no-cache curl tzdata && \
    cp /usr/share/zoneinfo/Asia/Shanghai /etc/localtime && \
    echo "Asia/Shanghai" > /etc/timezone

COPY --from=builder /build/target/mindforge-ai-*.jar /app/app.jar

# 本地文件存储目录（LOCAL 存储模式用）
RUN mkdir -p /app/data/files

ENV TZ=Asia/Shanghai \
    JAVA_OPTS="-Xms256m -Xmx768m -XX:+UseG1GC -Duser.timezone=Asia/Shanghai"

EXPOSE 8080

# 健康检查：探活接口返回 200/401/403 都算「进程活着且 Spring 已就绪」
HEALTHCHECK --interval=15s --timeout=5s --retries=5 --start-period=40s \
  CMD curl -s -o /dev/null -w "%{http_code}" http://localhost:8080/api/app/auth/me | grep -qE "^(200|401|403)$" || exit 1

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app/app.jar"]
