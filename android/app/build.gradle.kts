plugins { id("com.android.application") }

android {
    namespace = "com.nexora.remote"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.nexora.remote"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "0.2"
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    androidResources {
        noCompress += listOf("mdl", "fst", "ie", "mat", "stats", "dubm", "conf", "txt")
    }
}

dependencies {
    implementation("net.java.dev.jna:jna:5.13.0@aar")
    implementation("com.alphacephei:vosk-android:0.3.47")
}
