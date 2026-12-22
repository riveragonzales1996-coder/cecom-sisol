# Imagen del sistema. Etapa 1 compila; etapa 2 solo ejecuta (sin compilador ni código fuente).
FROM maven:3.9-eclipse-temurin-21 AS compilar
WORKDIR /src
# Maven Central a veces responde 429 («demasiados pedidos») a las máquinas de la nube (hallazgo 263).
# Solo en ese caso se espera y se repite; lo ya descargado se conserva. Cualquier otro error sale de inmediato.
RUN printf '%s\n' \
      '#!/bin/sh' \
      'i=1' \
      'while :; do' \
      '  mvn "$@" > /tmp/maven.log 2>&1; c=$?; cat /tmp/maven.log' \
      '  [ "$c" -eq 0 ] && exit 0' \
      '  if [ "$i" -ge 5 ] || ! grep -q "status code: 429" /tmp/maven.log; then exit "$c"; fi' \
      '  echo "Maven Central respondio 429 (intento $i de 5): espero $((i * 30)) s y repito."' \
      '  sleep $((i * 30)); i=$((i + 1))' \
      'done' > /usr/local/bin/maven-con-reintentos \
    && chmod +x /usr/local/bin/maven-con-reintentos
COPY pom.xml .
RUN maven-con-reintentos -B -ntp dependency:go-offline
COPY src ./src
RUN maven-con-reintentos -B -ntp -DskipTests -Dspotbugs.skip=true package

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
