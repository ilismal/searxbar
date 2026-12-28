import java.util.Properties

plugins {
    id("com.android.application")
}

// Firma de release: se lee de keystore.properties (no versionado). Ver README.
val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

android {
    namespace = "app.searxbar"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.searxbar"
        minSdk = 26
        targetSdk = 35
        versionCode = 5
        versionName = "1.4"
    }

    signingConfigs {
        if (keystoreProperties.containsKey("storeFile")) {
            create("release") {
                storeFile = file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        viewBinding = true
    }
    androidResources {
        // Permite elegir el idioma de la app en los ajustes del sistema (Android 13+)
        generateLocaleConfig = true
        // Sin los demás idiomas de las bibliotecas, que se mezclarían con el inglés de la app
        localeFilters += listOf("en", "es")
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.preference:preference-ktx:1.2.1")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.browser:browser:1.10.0")
    implementation("com.google.android.material:material:1.14.0")

    // Lint se resuelve aparte del classpath de buildscript: mismas versiones
    // parcheadas que en el build.gradle.kts raíz.
    constraints {
        add("androidLintTool", "org.bouncycastle:bcprov-jdk18on:1.85")
        add("androidLintTool", "org.bouncycastle:bcpkix-jdk18on:1.85")
        add("androidLintTool", "com.google.guava:guava:33.7.2-jre")
        add("androidLintTool", "org.apache.commons:commons-lang3:3.18.0")
    }
}
