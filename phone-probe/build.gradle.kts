plugins {
    id("com.android.application") version "8.5.2"
}
android {
    namespace = "io.karoomedia.phoneprobe"
    compileSdk = 35
    defaultConfig {
        applicationId = "io.karoomedia.phoneprobe"
        minSdk = 31
        targetSdk = 35
        versionCode = 10
        versionName = "0.10"
    }
    sourceSets.getByName("main").java.srcDir("../probe-shared/src/main/java")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
}
