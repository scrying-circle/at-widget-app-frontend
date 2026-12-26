import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
// Release signing. Copy keystore.properties.example to keystore.properties (git-ignored) and fill it in.
val signing = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "nz.atboard"
    compileSdk = 36
    defaultConfig {
        applicationId = "nz.nextup.widget"
        minSdk = 26
        targetSdk = 36
        versionCode = 7
        versionName = "1.1.2"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Default server for everyone who installs the app; see BACKEND.md.
        // Set in gradle.properties (or ~/.gradle/gradle.properties): atboard.serverUrl=https://...
        val server = (project.findProperty("atboard.serverUrl") as String?).orEmpty().trim().trimEnd('/')
        buildConfigField("String", "SERVER_URL", "\"$server\"")
    }
    signingConfigs {
        if (!signing.isEmpty) create("release") {
            storeFile = rootProject.file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }
    buildTypes {
        debug { applicationIdSuffix = ".debug" } // sits beside the signed app instead of replacing it
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release") // null = unsigned
        }
    }
    buildFeatures { buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation(project(":core"))
    testImplementation(kotlin("test-junit"))
    testImplementation("org.json:json:20240303") // android.jar only has stubs on the JVM
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
