# Llave de firma SOLO de pruebas

`cecom-pruebas.p12` firma la **versión de pruebas** de la app (`pe.cecom.agente.pruebas`). Está en el
repositorio a propósito, para que cada versión de prueba se pueda instalar encima de la anterior sin
borrar nada en el celular.

- **No es un secreto** y **no sirve para la app real**: cualquiera con este repositorio puede firmar
  con ella. Su clave (`solo-pruebas`) está escrita en `app/build.gradle.kts`.
- La app real (`pe.cecom.agente`) se firmará con otra llave que crea y guarda el responsable, **fuera
  del repositorio** (docs/DISENO_F2.md §13). Esa llave nunca se sube a GitHub ni se manda por chat.
- Huella SHA-256 del certificado de pruebas:
  `DA:CB:A0:3E:99:9E:6E:6D:8F:F0:97:33:4B:4B:F9:6C:1E:9A:D5:EB:C2:B4:CF:C4:A0:CA:C0:56:19:14:87:77`
- Creada el 2026-12-08 con `keytool` (RSA de 3072 bits, válida 30 años, alias `pruebas`).
