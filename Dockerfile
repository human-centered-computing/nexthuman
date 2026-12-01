# Multi-stage build for NextHuman NH-P02 local oversight pilot.
# Base images are pinned by immutable manifest digest matching NextDeveloper.

FROM maven:3.9.9-eclipse-temurin-21-noble@sha256:2fa8b35172589aafa259fe953f4829859169bb0516f28f2b5a027c7c52017bee AS build
WORKDIR /workspace
COPY pom.xml ./
RUN mvn -B -q dependency:go-offline
COPY src src
RUN mvn -B test package

FROM eclipse-temurin:21-jre-noble@sha256:5112224de7021c323cbd1ba750c49c4366525aaa91d0b24ce8fe8708f78e4600 AS runtime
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
