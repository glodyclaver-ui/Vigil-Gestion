# Vigil Gestion (Java 21, Spring Boot). Construction en deux étapes : l'image finale ne contient
# ni Maven ni les sources, seulement le JRE et l'application ; elle tourne sans privilège.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B -DskipTests package

FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S vigil && adduser -S -D -H -G vigil -u 10001 vigil \
 && mkdir -p /data/pieces && chown vigil:vigil /data/pieces
COPY --from=build /src/target/vigil-gestion.jar /app/app.jar
USER vigil
EXPOSE 8080
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70 -Djava.io.tmpdir=/tmp -Djava.security.egd=file:/dev/urandom"
HEALTHCHECK --interval=10s --timeout=3s --start-period=60s --retries=10 \
  CMD wget -q -O /dev/null http://127.0.0.1:8080/gestion/actuator/health || exit 1
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
