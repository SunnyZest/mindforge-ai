# ==============================================================================
# MindForge AI Java 后端 Dockerfile
# 直接基于本地打包好的 JAR 包构建最小化 JRE 21 运行镜像（秒级构建，国内服务器免 Maven 下载）
# ==============================================================================
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

# 设置时区与基础工具
RUN apk add --no-cache curl tzdata && \
    cp /usr/share/zoneinfo/Asia/Shanghai /etc/localtime && \
    echo "Asia/Shanghai" > /etc/timezone

# 复制已打包好的 jar 包（本地通过 mvnw clean package -DskipTests 打包）
COPY target/mindforge-ai-*.jar app.jar

# 创建本地文件持久化目录
RUN mkdir -p /app/data/files

# JVM 内存与时区参数
# 4核4G 规格调优：堆建议 512M~768M（G1GC 垃圾回收），结合元空间常驻约 1G，
# 与同机 MySQL(450M)、Python AI(600M)、Redis(50M) 完美并存，机器无压力。
# 外部可通过环境变量 JAVA_OPTS 动态覆盖。
ENV TZ=Asia/Shanghai \
    JAVA_OPTS="-Xms256m -Xmx768m -XX:+UseG1GC -Duser.timezone=Asia/Shanghai"

EXPOSE 8080

# 容器健康检查：探测认证接口的「未授权」响应（401）——
# 有响应就说明 Tomcat 和 Spring 都起来了。
HEALTHCHECK --interval=15s --timeout=5s --retries=5 --start-period=40s \
  CMD curl -s -o /dev/null -w "%{http_code}" http://localhost:8080/api/app/auth/me | grep -qE "^(200|401|403)$" || exit 1

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app/app.jar"]
