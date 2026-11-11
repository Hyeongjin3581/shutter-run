# 셔터 런: 화면(Vite 빌드 결과)과 게임 서버(Spring Boot)를 이미지 하나로 만든다.
# Render 기본 런타임에는 Java가 없어서 Docker로 배포한다. Oracle Cloud(ARM 서버)에도 같은 이미지를 쓴다.
# 단계를 나눈 이유: 최종 이미지에는 JRE와 jar만 남기고 Node·Gradle·소스는 넣지 않기 위해서다.
#
# --platform=$BUILDPLATFORM: 화면·jar 빌드 결과는 CPU 종류와 무관하므로 빌드 단계는 빌드하는 컴퓨터(x86)에서
# 그대로 돌리고, 마지막 실행 단계만 대상(arm64/amd64)용 JRE 이미지로 만든다. ARM 흉내(QEMU)로 Gradle을 돌리면 몇 배 느리다.

# 1) 화면 빌드
FROM --platform=$BUILDPLATFORM node:24-alpine AS client
WORKDIR /app/client
# package*.json을 먼저 복사하면 의존성이 바뀌지 않았을 때 npm ci 단계를 캐시로 건너뛴다.
COPY client/package.json client/package-lock.json ./
RUN npm ci
COPY client/ ./
RUN npm run build

# 2) 서버 빌드 (화면 빌드 결과를 static/ 아래에 넣어서 jar에 포함)
FROM --platform=$BUILDPLATFORM eclipse-temurin:21-jdk AS server
WORKDIR /app/server
COPY server/gradlew server/settings.gradle server/build.gradle ./
COPY server/gradle ./gradle
COPY server/src ./src
COPY --from=client /app/client/dist ./src/main/resources/static
# 테스트는 CI(GitHub Actions)에서 돌리므로 이미지 빌드에서는 건너뛴다.
RUN chmod +x gradlew && ./gradlew --no-daemon bootJar -x test

# 3) 실행
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=server /app/server/build/libs/*.jar app.jar
# 기본값은 Render 무료 인스턴스(RAM 512MB, CPU 매우 작음) 기준이다. Oracle 서버에서는 compose에서 덮어쓴다.
# - MaxRAMPercentage: 힙을 컨테이너 메모리의 70%로 제한(나머지는 메타스페이스·스레드 스택 등)
# - UseSerialGC: CPU가 적을 때 병렬 GC 스레드보다 부담이 작다
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70 -XX:+UseSerialGC"
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
