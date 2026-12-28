import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

val versionZapea =
    Properties().apply {
        rootProject.file("version.properties").inputStream().use { load(it) }
    }
val numeroEnPlus =
    providers
        .gradleProperty("numeroEnPlus")
        .orElse("0")
        .get()
        .toInt()

kotlin {
    jvmToolchain(17)
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

android {
    namespace = "app.zapea.tv"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.zapea.tv"
        minSdk = 25
        targetSdk = 35
        versionCode = versionZapea.getProperty("numero").toInt() + numeroEnPlus
        versionName = versionZapea.getProperty("nom")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        // Aucune signature ici : elle se fait dans un travail séparé, sans Gradle.
        release {
            isMinifyEnabled = false
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // L'essai de migration repart du schéma de chaque version publiée.
    sourceSets {
        getByName("androidTest").assets.srcDir("$projectDir/schemas")
    }

    lint {
        abortOnError = true
        error += "MissingTranslation"
    }
}

dependencies {
    implementation(project(":coeur"))
    implementation(platform(libs.compose.bom))
    implementation(libs.activity.compose)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.tv.material)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.coroutines.android)
    implementation(libs.room.runtime)
    ksp(libs.room.compiler)

    testImplementation(libs.junit)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.core)
    androidTestImplementation(libs.test.junit)
    debugImplementation(libs.compose.ui.test.manifest)
}
