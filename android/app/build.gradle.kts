plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "io.usbc.bridge"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.usbc.bridge"
        minSdk = 26
        targetSdk = 36
        versionCode = 4
        versionName = "0.4.0-dev"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { jvmToolchain(17) }
dependencies { implementation(project(":core-domain")) }
