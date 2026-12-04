# Multi-stage build for NextHuman NH-P02 local oversight pilot.
# Base images are pinned by immutable manifest digest matching NextDeveloper.

FROM maven:3.10.2-eclipse-temurin-25-noble@sha256:683ef25a79a554853a86074418a2c9873edf9feebfca6d305baaddce3f22d42a AS build
WORKDIR /workspace
COPY pom.xml ./
RUN mvn -B -q dependency:go-offline
COPY src src
RUN mvn -B test package

FROM eclipse-temurin:25.0.5.1_2-jre-noble@sha256:22979b66470fe2b26bfe2716793388ddcc131cc6965772f1d0383c8154138fdd AS runtime
RUN groupadd --gid 10002 nexthuman && \
    useradd --uid 10002 --gid 10002 --create-home --shell /usr/sbin/nologin nexthuman && \
    apt-get update && apt-get install -y --no-install-recommends curl && \
    rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=build --chown=nexthuman:nexthuman /workspace/target/nexthuman-service-*.jar /app/nexthuman-service.jar
USER nexthuman
EXPOSE 8209
ENV SERVER_ADDRESS=0.0.0.0
ENV SERVER_PORT=8209
HEALTHCHECK --interval=10s --timeout=3s --start-period=20s --retries=6 \
    CMD curl -fsS http://127.0.0.1:${SERVER_PORT}/actuator/health || exit 1
ENTRYPOINT ["java", "-jar", "/app/nexthuman-service.jar"]
