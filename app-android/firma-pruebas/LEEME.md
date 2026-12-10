# Llave de firma de la app de pruebas

La **versión de pruebas** de la app (`pe.cecom.agente.pruebas`) se firma con una llave propia, para
que cada versión nueva se instale encima de la anterior sin borrar nada en el celular.

- Desde el 2026-12-10 el repositorio es público (D185), así que la llave **ya no está en el código**:
  es un secreto del repositorio en GitHub, llamado `FIRMA_PRUEBAS_P12` (el archivo `.p12` en base64).
  Solo la usa el paso «Firmar con la llave de pruebas» del séptimo filtro, que no ejecuta código del
  proyecto (D186). Sin el secreto, la app queda con la llave de depuración y no se entrega.
- Por qué importa: con la llave, alguien podría fabricar una «actualización» falsa que el celular de
  un agente aceptaría encima de la app de pruebas, con sus permisos y su registro.
- **Cómo se crea:** con doble clic en `crear-llave-pruebas.bat` (en la PC con Docker). La llave se
  crea en esa PC, dentro de Docker y sin internet, y queda solo en el portapapeles para pegarla en
  GitHub como el secreto `FIRMA_PRUEBAS_P12`; no se guarda en ningún archivo ni pasa por Claude. Solo
  deja su huella (no es secreta) en `huella-llave-pruebas.txt`, que se copia aquí y en
  `HUELLA_ESPERADA` del filtro: el filtro la comprueba en cada entrega.
- Huella SHA-256 del certificado de pruebas actual (EC P-256, válido 30 años, alias `pruebas`,
  creado por el usuario el 2026-12-10):
  `89:57:74:F9:3C:04:FB:BF:41:77:FB:30:E8:5E:22:24:F9:73:8C:F8:CC:D0:2A:8F:DF:A7:10:7D:4D:1A:2F:B6`
- **Llave antigua, retirada** (huella `DA:CB:A0:3E:99:9E:6E:6D:8F:F0:97:33:4B:4B:F9:6C:1E:9A:D5:EB:C2:B4:CF:C4:A0:CA:C0:56:19:14:87:77`):
  quedó a la vista en el historial. Toda app de pruebas firmada con ella se **desinstala** antes de
  instalar la nueva (el celular no acepta la nueva encima de la antigua).
- La app real (`pe.cecom.agente`) se firmará con otra llave que crea y guarda el responsable, fuera
  de GitHub (docs/DISENO_F2.md §13). Esa llave nunca se sube a GitHub ni se manda por chat.
- Para cambiar la llave de pruebas: repetir `crear-llave-pruebas.bat`, reemplazar el secreto y
  anotar la huella nueva aquí y en el filtro. La app instalada con la llave anterior se desinstala.
