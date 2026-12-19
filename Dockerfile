# 使用帶有 Maven 同 Java 21 嘅官方標準映像檔
FROM maven:3.9.6-eclipse-temurin-21 AS build
WORKDIR /app

# 先複製依賴設定與 Maven Wrapper，充分利用 Docker layer 快取加速部署
COPY pom.xml mvnw ./
COPY .mvn .mvn
RUN chmod +x mvnw && ./mvnw dependency:go-offline -B

# 再複製原始碼並打包
COPY src src
RUN ./mvnw package -DskipTests -B

# 執行階段（改用非 root 用戶運行提升容器安全）
FROM eclipse-temurin:21-jre
WORKDIR /app
RUN groupadd -r appgroup && useradd -r -g appgroup appuser
COPY --from=build --chown=appuser:appgroup /app/target/discount-web-0.0.1-SNAPSHOT.jar app.jar
USER appuser

EXPOSE 8080
CMD ["java", "-XX:+UseContainerSupport", "-XX:MaxRAMPercentage=70.0", "-XX:TieredStopAtLevel=1", "-jar", "app.jar"]
