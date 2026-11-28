# syntax=docker/dockerfile:1

FROM maven:3.9-eclipse-temurin-24 AS build
WORKDIR /app

COPY pom.xml .
COPY src ./src

RUN mvn clean package -DskipTests

FROM eclipse-temurin:24-jre
WORKDIR /app

RUN groupadd --system appuser && useradd --system --gid appuser --create-home appuser
COPY --from=build --chown=appuser:appuser /app/target/microservice-flights-gp-*.jar app.jar

USER appuser

ENV JAVA_OPTS="-XX:+UseSerialGC -Xss512k -XX:MaxRAMPercentage=75"
ENV PORT=8080
EXPOSE 8080

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar app.jar"]
