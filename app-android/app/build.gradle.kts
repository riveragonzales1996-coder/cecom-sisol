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
        versionCode = 28 // el servidor exige una versión mínima (GET /api/app/v1/version)
        versionName = "0.6.15"
        // Servidor de la app (https, D224). La app real solo habla con este; la de pruebas lo usa
        // por defecto y deja cambiarlo (modo Wi-Fi). Cambiarlo obliga a reinstalar la app.
        buildConfigField("String", "SERVIDOR", "\"https://cecomcontrol.com\"")
        buildConfigField("boolean", "MODO_PRUEBAS", "false")
        // D233: la app que se reparte no deja ver ni cambiar la dirección del servidor. Solo la
        // versión de depuración (que no se entrega) puede apuntar a otro, para el modo Wi-Fi.
        buildConfigField("boolean", "SERVIDOR_EDITABLE", "false")
    }

    buildTypes {
        getByName("debug") {
            applicationIdSuffix = ".depuracion"
            buildConfigField("boolean", "MODO_PRUEBAS", "true")
            buildConfigField("boolean", "SERVIDOR_EDITABLE", "true")
        }
        // R8 reduce y ofusca la app (hallazgo 133). No es una protección fuerte (el servidor decide
        // todo), pero dificulta alterarla. La de pruebas lo hereda: así se prueba igual que la real.
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // La que se instala en el celular para las pruebas: igual que la app real, pero acepta un
        // servidor de la red local por http (modo Wi-Fi, D165). Tiene otro identificador: puede
        // convivir con la app real en el mismo celular. Aquí se firma con la llave de depuración;
        // el filtro de GitHub la vuelve a firmar con la llave de pruebas, que es un secreto del
        // repositorio y nunca pasa por el código del proyecto (D186).
        create("pruebas") {
            initWith(getByName("release"))
            applicationIdSuffix = ".pruebas"
            versionNameSuffix = "-pruebas"
            signingConfig = signingConfigs.getByName("debug")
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
