# Reglas de R8 para la app del agente (hallazgo 133).
# Compose, AndroidX y las corrutinas traen sus propias reglas dentro de cada librería, y la app no
# usa reflexión (el JSON se arma a mano con org.json, que es parte de Android). Por eso aquí solo
# se conservan el archivo y la línea de cada error, para entender un cierre inesperado.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
