FROM node:24-bookworm-slim AS storefront
WORKDIR /storefront
ARG FRONTEND_COMMIT
RUN printf '%s' "$FRONTEND_COMMIT" | grep -Eq '^[0-9a-f]{40}$' \
    && apt-get update && apt-get install -y --no-install-recommends git ca-certificates \
    && git init && git fetch --depth=1 https://github.com/bandicharansaireddy/FrontEnd-side.git "$FRONTEND_COMMIT" \
    && git checkout --detach FETCH_HEAD && test "$(git rev-parse HEAD)" = "$FRONTEND_COMMIT"
RUN npm ci && VITE_API_BASE_URL=/api VITE_ENABLE_DEMO_CHECKOUT=false npm run build

FROM maven:3.9-eclipse-temurin-21 AS backend
WORKDIR /build
COPY pom.xml .
COPY src ./src
COPY --from=storefront /storefront/dist/ ./src/main/resources/static/
RUN mvn --batch-mode -DskipTests package

FROM eclipse-temurin:21-jre-jammy
WORKDIR /app
COPY --from=backend /build/target/freshmart-api-0.1.0-SNAPSHOT.jar /app/freshmart.jar
USER 10001:10001
ENV JAVA_TOOL_OPTIONS="-Xmx224m -Xss512k -XX:MaxMetaspaceSize=128m -XX:ReservedCodeCacheSize=32m -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError"
EXPOSE 10000
ENTRYPOINT ["java", "-jar", "/app/freshmart.jar"]
