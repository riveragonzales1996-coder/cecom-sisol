#!/usr/bin/env bash
# Compila y prueba la lógica de la app Android que NO depende de Android
# (app-android/app/src/main/java/pe/cecom/agente/logica), sin internet.
#
# Usa el compilador de Kotlin y JUnit que trae Gradle (/opt/gradle/lib): sirve en el entorno de
# Claude, que no llega a los repositorios de Android. Lo demás de la app se compila solo en GitHub
# (séptimo filtro). Uso:  bash herramientas/probar_logica_app.sh
set -euo pipefail
cd "$(dirname "$0")/.."

L="${GRADLE_LIB:-/opt/gradle/lib}"
KOTLIN=$(ls "$L"/kotlin-compiler-embeddable-*.jar | head -1)
STDLIB=$(ls "$L"/kotlin-stdlib-[0-9]*.jar | head -1)
VERSION=$(basename "$STDLIB" .jar | sed 's/kotlin-stdlib-//')
COMPILADOR="$KOTLIN:$STDLIB:$L/kotlin-script-runtime-$VERSION.jar:$L/kotlin-reflect-$VERSION.jar"
COMPILADOR="$COMPILADOR:$L/kotlin-daemon-embeddable-$VERSION.jar:$(ls "$L"/trove4j-*.jar | head -1)"
COMPILADOR="$COMPILADOR:$(ls "$L"/annotations-*.jar | head -1):$(ls "$L"/kotlinx-coroutines-core-jvm-*.jar | head -1)"
JUNIT="$(ls "$L"/junit-4*.jar | head -1):$(ls "$L"/hamcrest-core-*.jar | head -1)"

SALIDA=$(mktemp -d)
trap 'rm -rf "$SALIDA"' EXIT
LOGICA=app-android/app/src/main/java/pe/cecom/agente/logica
PRUEBAS=app-android/app/src/test/java/pe/cecom/agente/logica

# Corre un programa, muestra lo que dice (sin el aviso de Java del entorno) y conserva su resultado.
correr() {
  local texto codigo
  set +e
  texto=$("$@" 2>&1)
  codigo=$?
  set -e
  printf '%s\n' "$texto" | grep -v '^Picked up' || true
  return "$codigo"
}

echo "Compilando la lógica de la app con Kotlin $VERSION..."
correr java -cp "$COMPILADOR" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect \
  -Werror -cp "$STDLIB:$JUNIT" -d "$SALIDA" "$LOGICA"/*.kt "$PRUEBAS"/*.kt

CLASES=$(cd "$PRUEBAS" && ls *Test.kt | sed 's/\.kt$//; s/^/pe.cecom.agente.logica./')
echo "Ejecutando: $(echo $CLASES)"
# shellcheck disable=SC2086
correr java -cp "$SALIDA:$STDLIB:$JUNIT" org.junit.runner.JUnitCore $CLASES
