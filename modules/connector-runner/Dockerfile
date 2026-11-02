# syntax=docker/dockerfile:1

FROM maven:3.9.6-eclipse-temurin-21 AS build
WORKDIR /workspace

COPY pom.xml .
COPY modules/common-events/pom.xml modules/common-events/pom.xml
COPY modules/connector-sdk/pom.xml modules/connector-sdk/pom.xml
COPY modules/connector-runner/pom.xml modules/connector-runner/pom.xml
COPY modules/platform-api/pom.xml modules/platform-api/pom.xml
COPY modules/sandbox-runtime/pom.xml modules/sandbox-runtime/pom.xml
COPY modules/analytics/pom.xml modules/analytics/pom.xml

RUN mvn -q -pl modules/connector-runner -am dependency:go-offline

COPY modules/connector-sdk modules/connector-sdk
COPY modules/connector-runner modules/connector-runner
RUN mvn -q -pl modules/connector-runner -am -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /workspace/modules/connector-runner/target/connector-runner-0.0.1-SNAPSHOT.jar /app/connector-runner.jar
COPY --from=build /workspace/modules/connector-runner/target/lib /app/lib
ENTRYPOINT ["java", "-jar", "/app/connector-runner.jar"]
