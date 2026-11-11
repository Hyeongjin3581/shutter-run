# 셔터 런: 화면(Vite 빌드 결과)과 게임 서버(Spring Boot)를 이미지 하나로 만든다.
# Render 기본 런타임에는 Java가 없어서 Docker로 배포한다.
# 단계를 나눈 이유: 최종 이미지에는 JRE와 jar만 남기고 Node·Gradle·소스는 넣지 않기 위해서다.

# 1) 화면 빌드
FROM node:24-alpine AS client
WORKDIR /app/client
# package*.json을 먼저 복사하면 의존성이 바뀌지 않았을 때 npm ci 단계를 캐시로 건너뛴다.
COPY client/package.json client/package-lock.json ./
RUN npm ci
COPY client/ ./
RUN npm run build

# 2) 서버 빌드 (화면 빌드 결과를 static/ 아래에 넣어서 jar에 포함)
FROM eclipse-temurin:21-jdk AS server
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
# Render 무료 인스턴스는 RAM 512MB, CPU가 매우 작다.
# - MaxRAMPercentage: 힙을 컨테이너 메모리의 70%로 제한(나머지는 메타스페이스·스레드 스택 등)
# - UseSerialGC: CPU가 적을 때 병렬 GC 스레드보다 부담이 작다
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70 -XX:+UseSerialGC"
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
