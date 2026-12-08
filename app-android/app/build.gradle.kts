import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "pe.cecom.agente"
    // Se compila con Android 37.1: Compose 1.13 lo exige (versión «menor» del SDK). El objetivo
    // (targetSdk) sigue en 36: lo que exige Google Play y conserva la red local del modo Wi-Fi.
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "pe.cecom.agente" // D174: no se puede cambiar una vez repartida
        minSdk = 26 // Android 8.0 (D170)
        targetSdk = 36
        versionCode = 1 // el servidor exige una versión mínima (GET /api/app/v1/version)
        versionName = "0.1.0"
        // Servidor de la app real (https). Se fija al desplegar (F1.9); vacío = sin servidor.
        buildConfigField("String", "SERVIDOR", "\"\"")
        buildConfigField("boolean", "MODO_PRUEBAS", "false")
    }

    signingConfigs {
        // Llave SOLO de pruebas: está en el repositorio a propósito. No es un secreto y no sirve
        // para la app real; la llave de la app real la crea y la guarda el responsable.
        create("pruebas") {
            storeFile = rootProject.file("firma-pruebas/cecom-pruebas.p12")
            storeType = "pkcs12"
            storePassword = "solo-pruebas"
            keyAlias = "pruebas"
            keyPassword = "solo-pruebas"
        }
    }

    buildTypes {
        getByName("debug") {
            applicationIdSuffix = ".depuracion"
            buildConfigField("boolean", "MODO_PRUEBAS", "true")
        }
        getByName("release") {
            isMinifyEnabled = false
        }
        // La que se instala en el celular para las pruebas: igual que la app real, pero acepta un
        // servidor de la red local por http (modo Wi-Fi, D165) y va firmada con la llave de pruebas.
        // Tiene otro identificador: puede convivir con la app real en el mismo celular.
        create("pruebas") {
            initWith(getByName("release"))
            applicationIdSuffix = ".pruebas"
            versionNameSuffix = "-pruebas"
            signingConfig = signingConfigs.getByName("pruebas")
            buildConfigField("boolean", "MODO_PRUEBAS", "true")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        // Un error del análisis de Android detiene el filtro (el registro muestra los primeros).
        abortOnError = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    // Solo AndroidX, Compose y las corrutinas de Kotlin. Sin servicios de Google ni librerías de
    // terceros (D169).
    implementation(platform("androidx.compose:compose-bom:2026.11.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core:1.19.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    testImplementation("junit:junit:4.13.2")
    // org.json de verdad para las pruebas (el de Android solo funciona dentro del celular).
    testImplementation("org.json:json:20250517")
}

// Si una prueba falla, el registro del filtro muestra cuál y por qué.
tasks.withType<Test>().configureEach {
    testLogging {
        events("failed")
        exceptionFormat = TestExceptionFormat.FULL
    }
}
