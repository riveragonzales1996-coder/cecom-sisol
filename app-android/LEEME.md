# App Android del agente (F2)

Diseño: `docs/DISENO_F2.md`. Pruebas y revisión: `docs/INFORME_PRUEBAS_F2.md`.

- Kotlin y Jetpack Compose, Android 8.0 o superior. Sin servicios de Google ni librerías de terceros.
- Se compila **solo en GitHub** (séptimo filtro, «App Android»): el entorno de Claude no llega a los
  repositorios de Android. Gradle se instala en el filtro con versión y huella fijas; por eso no hay
  `gradlew` ni `gradle-wrapper.jar` aquí.
- La lógica que no depende de Android (`app/src/main/java/pe/cecom/agente/logica`) sí se puede
  compilar y probar sin internet: `bash herramientas/probar_logica_app.sh`.
- Tres versiones (tipos de compilación):
  - `pruebas`: la que se instala en el celular para probar. Acepta un servidor de la red local por
    http (modo Wi-Fi, D165). La firma el filtro de GitHub con la llave de pruebas, que es un secreto
    del repositorio y no está en el código (`firma-pruebas/LEEME.md`, D186). Identificador
    `pe.cecom.agente.pruebas`.
  - `release`: la app real. Solo https y sin pantalla para cambiar de servidor. Se firma con la llave
    del responsable (todavía no existe).
  - `debug`: solo para programar.
- Al entrar un cambio a `main`, el filtro deja el archivo instalable en la rama `apk-pruebas` (con su
  huella SHA-256). Las demás ramas no publican ahí (D276): su app se baja de su corrida en GitHub →
  Actions, apartado «Artifacts», archivo `app-pruebas` (se guarda 14 días).
