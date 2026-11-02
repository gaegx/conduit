# syntax=docker/dockerfile:1
# Independent Research service (not in diploma-platform reactor).

FROM maven:3.9.6-eclipse-temurin-21 AS build
WORKDIR /workspace

# Install shared event contracts from platform monorepo
COPY pom.xml .
COPY modules ./modules
RUN mvn -q -pl modules/common-events -am install -DskipTests

# Build standalone research service
COPY services/research/pom.xml /workspace/research/pom.xml
COPY services/research/src /workspace/research/src
RUN mvn -f /workspace/research/pom.xml -q -DskipTests package \
 && java -Djarmode=tools -jar /workspace/research/target/research-0.0.1-SNAPSHOT.jar \
      extract --layers --launcher --destination /layers

FROM eclipse-temurin:21-jre
WORKDIR /app

COPY --from=build /layers/dependencies/ ./
COPY --from=build /layers/spring-boot-loader/ ./
COPY --from=build /layers/snapshot-dependencies/ ./
COPY --from=build /layers/application/ ./

EXPOSE 8084
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
