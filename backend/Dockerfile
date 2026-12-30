FROM maven:3.10.2-eclipse-temurin-17-noble AS build
WORKDIR /build

COPY pom.xml .
COPY src ./src

RUN mvn -B -DskipTests package

FROM eclipse-temurin:17-jre-jammy
WORKDIR /app

RUN apt-get update\
     && apt-get install -y --no-install-recommends curl \
        && rm -rf /var/lib/apt/lists/*

COPY --from=build /build/target/korean-pathway-crm-*.jar /app/app.jar

USER 10001:10001
EXPOSE 8081

ENTRYPOINT ["java", "-jar", "/app/app.jar"]