plugins { id("com.android.application") }
android {
    namespace = "com.callscribe.voiptest"
    compileSdk = 37
    defaultConfig { applicationId = "com.callscribe.voiptest"; minSdk = 26; targetSdk = 34; versionCode = 1; versionName = "test-only" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
androidComponents { beforeVariants(selector().withBuildType("release")) { it.enable = false } }
