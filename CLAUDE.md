# Reglas para Claude en CECOM SISOL

Estas reglas las puso el usuario el 2026-12-23 (D274). Protegen lo que ya funciona.

## Siempre
- Hablar en español.
- Nada entra a `main` sin el visto bueno expreso del usuario. Siempre por rama y pull request, y **el pull request lo une el usuario**, nunca Claude.
- Cambiar solo lo que el usuario pidió. Si hay que tocar otra cosa, preguntarle antes.
- Una sola conversación a la vez en la misma rama.
- No usar `[skip ci]` en una rama que va a un pull request: los filtros quedarían pendientes y no se podría unir.
- Subir siempre con el nombre de la rama: `git push origin <rama>`. Sin forzar y sin borrar ramas ni tags de GitHub.
- Nunca editar una migración que ya existe en `src/main/resources/db/migration`: se crea una nueva con el número siguiente.
- Al terminar: decir qué archivos cambiaron y actualizar `docs/TRASPASO.md`. Las decisiones van en `DECISIONES.md`.

## Zonas protegidas: no se tocan sin preguntar al usuario
La lista exacta que hace saltar el permiso está en `.claude/settings.json`. Si se crea o se mueve un archivo de estas zonas, actualizar las dos listas.

`J` = `src/main/java/pe/sisol/cecom` · `W` = `src/main/resources/static` · `A` = `app-android/app/src/main`

| Zona | Archivos |
|---|---|
| GPS y geocercas | `J/mapa/`, `J/fuerazona/`, `J/app/ServicioAppUbicacion.java`, `J/dominio/` (`Geo`, `ReglasGps`, `EstadoGps`, `MotivoSinUbicacion`), `W/js/mapa.js` |
| Llegada y relevos | `J/operacion/`, `J/cobertura/`, `J/dominio/` (`Turnos`, `EquiposDelRelevo`), `W/js/operacion.js`, `W/js/cobertura.js` |
| Tareo | `J/tareo/`, `W/js/tareo.js` |
| Ingreso y permisos | `J/acceso/`, `J/config/`, `J/app/` (`ServicioAppIngreso`, `ServicioAppSesion`, `FiltroAgenteApp`, `AgenteActual`, `Secretos`), `W/ingreso.html`, `W/js/ingreso.js` |
| Ubicación en la app Android | `A/AndroidManifest.xml` y, en `A/java/pe/cecom/agente/`: `celular/` (`ServicioTurno`, `EnvioDeUbicaciones`, `UbicacionDeLlegada`, `UbicacionDeEmergencia`, `Vigia`, `Celular`, `Revision`), `datos/ColaUbicaciones.kt`, `logica/Cola.kt` |

También piden permiso las migraciones y la carpeta `.claude`.

## Los candados
- GitHub: reglas `candado-main` (pull request y 8 filtros en verde) y `candado-versiones` (tags `servidor-*` y `version-*`).
- En la máquina: `.claude/hooks/candado-git.sh` bloquea las subidas prohibidas. Si bloquea algo, avisar al usuario; no buscar otra forma de hacerlo.
- No quitar ni cambiar ningún candado: eso lo hace el usuario.

## Para empezar
Leer la primera entrada de `docs/TRASPASO.md` y partir de `main`.
