plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.smc.overlay"
    compileSdk = 34
    defaultConfig { applicationId = "com.smc.overlay"; minSdk = 30; targetSdk = 34; versionCode = 16; versionName = "2.7" }
    // คีย์เดิมทุกครั้ง ติดตั้งทับได้ โปรไฟล์ในเครื่องไม่หาย
    signingConfigs { getByName("debug") { storeFile = file("debug.keystore"); storePassword = "android"; keyAlias = "androiddebugkey"; keyPassword = "android" } }
    buildTypes { getByName("debug") { signingConfig = signingConfigs.getByName("debug") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-ktx:1.9.0")
    implementation("com.google.mlkit:text-recognition:16.0.0")
}
