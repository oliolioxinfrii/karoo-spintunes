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
        versionCode = 20
        versionName = "0.20"
    }
    sourceSets.getByName("main").java.srcDir("../probe-shared/src/main/java")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
}

dependencies {
    implementation("io.hammerhead:karoo-ext:1.1.9")
    implementation("com.google.zxing:core:3.4.1")
}
