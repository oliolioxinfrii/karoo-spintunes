plugins {
    id("com.android.application") version "8.5.2"
}
android {
    namespace = "io.karoomedia.bleprobe"
    compileSdk = 35
    defaultConfig {
        applicationId = "io.karoomedia.bleprobe"
        minSdk = 26
        targetSdk = 27
        versionCode = 1
        versionName = "0.1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
}
