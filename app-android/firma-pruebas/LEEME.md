# Llave de firma de la app de pruebas

La **versión de pruebas** de la app (`pe.cecom.agente.pruebas`) se firma con una llave propia, para
que cada versión nueva se instale encima de la anterior sin borrar nada en el celular.

- Desde el 2026-12-10 el repositorio es público (D185), así que la llave **ya no está en el código**:
  es un secreto del repositorio en GitHub, llamado `FIRMA_PRUEBAS_P12` (el archivo `.p12` en base64).
  Solo la usa el paso «Firmar con la llave de pruebas» del séptimo filtro, que no ejecuta código del
  proyecto (D186). Sin el secreto, la app queda con la llave de depuración y no se entrega.
- Por qué importa: con la llave, alguien podría fabricar una «actualización» falsa que el celular de
  un agente aceptaría encima de la app de pruebas, con sus permisos y su registro.
- Huella SHA-256 del certificado de pruebas actual (EC P-256, válido 30 años, alias `pruebas`, creado
  el 2026-12-10; el filtro la comprueba en cada entrega):
  `E3:27:AB:45:FA:98:4A:08:6D:3C:38:F2:C1:43:9E:37:C3:F8:8B:5D:3D:53:97:84:31:1A:65:26:1D:9F:AA:EC`
- **Llave antigua, retirada** (huella `DA:CB:A0:3E:99:9E:6E:6D:8F:F0:97:33:4B:4B:F9:6C:1E:9A:D5:EB:C2:B4:CF:C4:A0:CA:C0:56:19:14:87:77`):
  quedó a la vista en el historial. Toda app de pruebas firmada con ella se **desinstala** antes de
  instalar la nueva (el celular no acepta la nueva encima de la antigua).
- La app real (`pe.cecom.agente`) se firmará con otra llave que crea y guarda el responsable, fuera
  de GitHub (docs/DISENO_F2.md §13). Esa llave nunca se sube a GitHub ni se manda por chat.
- Para cambiar la llave de pruebas: crear otra con `keytool` (PKCS12, alias `pruebas`, clave
  `solo-pruebas`: la clave no es secreta, el archivo sí), guardar su base64 como el secreto
  `FIRMA_PRUEBAS_P12` y poner la huella nueva aquí y en `HUELLA_ESPERADA` del filtro.
