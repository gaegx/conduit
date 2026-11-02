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
RUN mvn -q -pl modules/sandbox-runtime -am dependency:go-offline

COPY modules modules
RUN mvn -q -pl modules/sandbox-runtime -am -DskipTests package
RUN java -Djarmode=tools -jar modules/sandbox-runtime/target/sandbox-runtime-0.0.1-SNAPSHOT.jar extract --layers --launcher --destination /layers

FROM eclipse-temurin:21-jre
WORKDIR /app

COPY --from=build /layers/dependencies/ ./
COPY --from=build /layers/spring-boot-loader/ ./
COPY --from=build /layers/snapshot-dependencies/ ./
COPY --from=build /layers/application/ ./

EXPOSE 8081
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
