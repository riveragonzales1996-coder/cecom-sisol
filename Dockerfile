# Imagen del sistema. Etapa 1 compila; etapa 2 solo ejecuta (sin compilador ni código fuente).
FROM maven:3.9-eclipse-temurin-21 AS compilar
WORKDIR /src
# Maven Central a veces responde 429 («demasiados pedidos») a las máquinas de la nube (hallazgo 263).
# Solo en ese caso se repite, y desde el segundo intento se baja del espejo oficial de Maven Central que
# mantiene Google (hallazgo 298): son los mismos archivos y Maven comprueba la huella de cada uno. Lo ya
# descargado se conserva. Cualquier otro error sale de inmediato.
RUN printf '%s\n' \
      '<settings><mirrors><mirror><id>espejo-google</id><mirrorOf>central</mirrorOf>' \
      '<url>https://maven-central.storage-download.googleapis.com/maven2/</url></mirror></mirrors></settings>' \
      > /usr/local/etc/maven-espejo.xml \
    && printf '%s\n' \
      '#!/bin/sh' \
      'i=1; espejo=' \
      'while :; do' \
      '  mvn $espejo "$@" > /tmp/maven.log 2>&1; c=$?; cat /tmp/maven.log' \
      '  [ "$c" -eq 0 ] && exit 0' \
      '  if [ "$i" -ge 5 ] || ! grep -q "status code: 429" /tmp/maven.log; then exit "$c"; fi' \
      '  espejo="-s /usr/local/etc/maven-espejo.xml"' \
      '  echo "Maven Central respondio 429 (intento $i de 5): espero $((i * 10)) s y sigo con el espejo de Google."' \
      '  sleep $((i * 10)); i=$((i + 1))' \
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
# Qué versión es (D284): la pone despliegue/instalar-servidor.sh; vacía en una PC de pruebas.
ARG CECOM_VERSION_CODIGO="" CECOM_VERSION_CAMBIO="" CECOM_VERSION_APROBADA="" CECOM_VERSION_INSTALADA=""
ENV CECOM_VERSION_CODIGO=$CECOM_VERSION_CODIGO \
    CECOM_VERSION_CAMBIO=$CECOM_VERSION_CAMBIO \
    CECOM_VERSION_APROBADA=$CECOM_VERSION_APROBADA \
    CECOM_VERSION_INSTALADA=$CECOM_VERSION_INSTALADA
# Si se queda sin memoria, el sistema se detiene (y Docker o la nube lo reinician) en vez de quedar
# funcionando a medias. Los archivos temporales van a /tmp, el único lugar donde puede escribir.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-XX:+ExitOnOutOfMemoryError", "-Djava.io.tmpdir=/tmp", "-Djava.awt.headless=true", "-jar", "/app/cecom.jar"]
