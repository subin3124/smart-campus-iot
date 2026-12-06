# 1단계: Gradle 로 jar 를 만든다 (호스트에 Java 가 없어도 빌드된다)
FROM gradle:8.14-jdk21 AS build
WORKDIR /src
COPY build.gradle settings.gradle ./
# 의존성만 먼저 받아 두면 소스를 고칠 때 다시 받지 않는다 (실패해도 무시)
RUN gradle --no-daemon dependencies > /dev/null 2>&1 || true
COPY src ./src
RUN gradle --no-daemon bootJar -x test

# 2단계: JRE 만 담은 작은 이미지에서 실행한다
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /src/build/libs/app.jar app.jar
# SQLite 파일은 /data (compose 의 볼륨) 에 둔다
RUN mkdir -p /data
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -XX:+UseSerialGC"
EXPOSE 8000
# 127.0.0.1 이 아니라 모든 인터페이스(0.0.0.0)에서 받는다 — Spring Boot 기본값이 그렇다
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
