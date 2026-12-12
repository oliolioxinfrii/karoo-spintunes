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
        versionCode = 2
        versionName = "0.2"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
}
