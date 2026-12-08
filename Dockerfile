# Imagen del sistema. Etapa 1 compila; etapa 2 solo ejecuta (sin compilador ni código fuente).
FROM maven:3.9-eclipse-temurin-21 AS compilar
WORKDIR /src
COPY pom.xml .
RUN mvn -B -ntp dependency:go-offline
COPY src ./src
RUN mvn -B -ntp -DskipTests -Dspotbugs.skip=true package

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 cecom
WORKDIR /app
COPY --from=compilar /src/target/cecom-*.jar /app/cecom.jar
USER cecom
EXPOSE 8080
ENV SPRING_PROFILES_ACTIVE=prod TZ=UTC
# Si se queda sin memoria, el sistema se detiene (y Docker o la nube lo reinician) en vez de quedar
# funcionando a medias. Los archivos temporales van a /tmp, el único lugar donde puede escribir.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-XX:+ExitOnOutOfMemoryError", "-Djava.io.tmpdir=/tmp", "-Djava.awt.headless=true", "-jar", "/app/cecom.jar"]
