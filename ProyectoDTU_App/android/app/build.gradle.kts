import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "esimez.iceimpulsa.PoyectoDTU"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "esimez.iceimpulsa.PoyectoDTU"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Llave de Google Maps (la misma de GeoMB). Se lee de local.properties
        // para que nunca se suba a GitHub:  MAPS_API_KEY=AIza...
        val locales = Properties()
        val archivoLocal = rootProject.file("local.properties")
        if (archivoLocal.exists()) archivoLocal.inputStream().use { locales.load(it) }
        manifestPlaceholders["mapsApiKey"] = locales.getProperty("MAPS_API_KEY", "")

        // Servidor del Proyecto DTU (consulta desde cualquier red). La clave de SOLO LECTURA
        // va en local.properties (no se sube):  DTU_CLAVE_APP=<64 hex que imprime deploy_backend.sh>
        // Sin clave, la app funciona igual que antes, solo por la red local / Bluetooth.
        buildConfigField("String", "DTU_NUBE_URL",
            "\"" + locales.getProperty("DTU_NUBE_URL", "https://geomb.duckdns.org") + "\"")
        buildConfigField("String", "DTU_CLAVE_APP", "\"" + locales.getProperty("DTU_CLAVE_APP", "") + "\"")
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
        }
    }
    buildFeatures {
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.activity.ktx)
    implementation(libs.appcompat)
    implementation(libs.constraintlayout)
    implementation(libs.material)
    implementation(libs.play.services.maps)
    testImplementation(libs.junit)
    testImplementation("org.json:json:20240303")   // org.json real para pruebas de Ruta en la JVM
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.ext.junit)
}