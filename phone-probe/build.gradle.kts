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
        versionCode = 17
        versionName = "0.17"
    }
    sourceSets.getByName("main").java.srcDir("../probe-shared/src/main/java")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
}

 dependencies {
    implementation("com.google.zxing:core:3.4.1")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
}
