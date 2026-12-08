// Versiones fijas, comprobadas el 2026-12-08 en la documentación oficial (docs/DISENO_F2.md §13):
// - Android Gradle Plugin 9.5.3: pide Gradle 9.6.0 o superior y JDK 17 o superior. Trae Kotlin
//   integrado (no se aplica org.jetbrains.kotlin.android).
// - El plugin de Compose fija también la versión de Kotlin del proyecto (2.4.21).
plugins {
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
}
