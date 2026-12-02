FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
COPY src src
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp -DskipTests package

FROM eclipse-temurin:21-jre-jammy
RUN apt-get update && apt-get install -y --no-install-recommends curl fonts-dejavu-core ffmpeg && rm -rf /var/lib/apt/lists/* && useradd --system --uid 10001 study
WORKDIR /app
COPY --from=build /src/target/study-1.0.0.jar /app/study.jar
USER 10001
ENTRYPOINT ["java", "-jar", "/app/study.jar"]
