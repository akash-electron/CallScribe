import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.Base64
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release credentials live in the environment or ~/CallScribe-keys, never git.
// With no credentials, assembleRelease remains a useful unsigned local build.
val repositoryPath = rootProject.projectDir.parentFile.canonicalFile.toPath()
fun outsideRepository(file: File): File = file.canonicalFile.also {
    require(!it.toPath().startsWith(repositoryPath)) { "Signing files must be outside the repository." }
}
val signingPropertiesFile = outsideRepository(File(
    System.getenv("CALLSCRIBE_KEYSTORE_PROPERTIES")
        ?: "${System.getProperty("user.home")}/CallScribe-keys/keystore.properties"
))
val releaseKeys = Properties().apply {
    if (signingPropertiesFile.isFile) signingPropertiesFile.inputStream().use { load(it) }
}
fun signingValue(environment: String, property: String): String? =
    System.getenv(environment)?.takeIf { it.isNotBlank() }
        ?: releaseKeys.getProperty(property)?.takeIf { it.isNotBlank() }

val encodedKeystore = System.getenv("CALLSCRIBE_KEYSTORE_BASE64")?.takeIf { it.isNotBlank() }
val keystorePath = signingValue("CALLSCRIBE_KEYSTORE_PATH", "storeFile")
val keystorePassword = signingValue("CALLSCRIBE_KEYSTORE_PASSWORD", "storePassword")
val signingAlias = signingValue("CALLSCRIBE_KEY_ALIAS", "keyAlias")
val signingPassword = signingValue("CALLSCRIBE_KEY_PASSWORD", "keyPassword")
val anySigningValue = listOf(encodedKeystore, keystorePath, keystorePassword, signingAlias, signingPassword).any { it != null }
val requireSigning = System.getenv("CALLSCRIBE_REQUIRE_SIGNING") == "true"
val releaseKeystore: File? = if (anySigningValue || requireSigning) {
    require((encodedKeystore != null || keystorePath != null) && keystorePassword != null && signingAlias != null && signingPassword != null) {
        "Release signing needs CALLSCRIBE_KEYSTORE_PATH (or CALLSCRIBE_KEYSTORE_BASE64), CALLSCRIBE_KEYSTORE_PASSWORD, CALLSCRIBE_KEY_ALIAS and CALLSCRIBE_KEY_PASSWORD; or a complete external keystore.properties."
    }
    if (keystorePath != null) {
        val selected = File(keystorePath)
        outsideRepository(if (selected.isAbsolute) selected else File(signingPropertiesFile.parentFile, keystorePath))
            .also { require(it.isFile) { "The external release keystore does not exist." } }
    } else {
        // Decode only when supplied. Temp files stay outside git, with owner-only
        // permissions, and are removed when this Gradle JVM exits (CI: --no-daemon).
        val tempRoot = outsideRepository(File(System.getProperty("java.io.tmpdir")))
        val directory = Files.createTempDirectory(tempRoot.toPath(), "callscribe-signing-")
        val keyFile = directory.resolve("release.jks")
        if (Files.getFileStore(directory).supportsFileAttributeView("posix")) {
            Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"))
            Files.createFile(keyFile, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
        } else {
            Files.createFile(keyFile)
        }
        directory.toFile().deleteOnExit()
        keyFile.toFile().deleteOnExit()
        Files.write(keyFile, Base64.getMimeDecoder().decode(encodedKeystore))
        keyFile.toFile()
    }
} else null

android {
    namespace = "com.callscribe.app"
    compileSdk = 37
    ndkVersion = "28.2.13676358"
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    defaultConfig {
        applicationId = "com.callscribe.app"
        minSdk = 26
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        targetSdk = 34
        versionCode = providers.environmentVariable("CALLSCRIBE_VERSION_CODE").orNull?.toInt() ?: 1
        versionName = providers.environmentVariable("CALLSCRIBE_VERSION_NAME").orNull ?: "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = keystorePassword
                keyAlias = signingAlias
                keyPassword = signingPassword
            }
        }
    }
    buildTypes {
        debug {
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
            buildFeatures.resValues = true
            resValue("string", "debug_app_name", "CallScribe Dev")

            // The main FileProvider authority is fixed to the release ID. A generated
            // debug-only overlay keeps both apps installable without changing release.
            val debugManifest = layout.buildDirectory.file("generated/onboardingDebug/AndroidManifest.xml")
            val generateOnboardingDebugManifest = tasks.register("generateOnboardingDebugManifest") {
                outputs.file(debugManifest)
                doLast {
                    debugManifest.get().asFile.apply {
                        parentFile.mkdirs()
                        writeText("""
                            <manifest xmlns:android="http://schemas.android.com/apk/res/android"
                                xmlns:tools="http://schemas.android.com/tools">
                                <application android:label="@string/debug_app_name" tools:replace="android:label">
                                    <provider android:name="androidx.core.content.FileProvider"
                                        android:authorities="${'$'}{applicationId}.fileprovider"
                                        tools:replace="android:authorities" />
                                </application>
                            </manifest>
                        """.trimIndent())
                    }
                }
            }
            sourceSets.getByName("debug").manifest.srcFile(debugManifest)
            tasks.matching { it.name == "processDebugMainManifest" }.configureEach {
                dependsOn(generateOnboardingDebugManifest)
            }
        }
        release {
            // Temporary launch-safety workaround: the minified release crashes
            // at startup with No ActivityResultRegistryOwner. The proper R8
            // fix is tracked in android/R8-TODO.md.
            isMinifyEnabled = false
            isShrinkResources = false
            if (releaseKeystore != null) signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        aidl = true
        compose = true
        buildConfig = true
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

// Stable download name, without renaming AGP's own outputs or hiding unsigned status.
val packageReleaseApk by tasks.registering(Copy::class) {
    dependsOn("assembleRelease")
    from(layout.buildDirectory.dir("outputs/apk/release")) {
        include("*.apk")
        rename { "CallScribe-Android.apk" }
    }
    into(layout.buildDirectory.dir("outputs/releases"))
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.10.2")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("androidx.documentfile:documentfile:1.1.0")
    implementation("androidx.security:security-crypto:1.1.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.googlecode.libphonenumber:libphonenumber:9.0.45")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("com.google.zxing:core:3.5.4")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("org.conscrypt:conscrypt-android:2.10.0")
    implementation("net.i2p.crypto:eddsa:0.3.0")

    constraints {
        implementation("com.google.crypto.tink:tink-android:1.24.0") {
            because("Keep Jetpack Security's cryptography dependency on the current stable release")
        }
    }

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test:2.5.0")
    testImplementation("org.json:json:20260814")
    testImplementation("org.robolectric:robolectric:4.16.1")
    testImplementation("androidx.work:work-testing:2.12.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}

// Never let call identities, note content or exceptions reach logcat.
val checkPrivateLogging by tasks.registering {
    val sources = fileTree("src/main/java") { include("**/*.kt", "**/*.java") }
    inputs.files(sources)
    doLast {
        val logger = Regex("(?:\\bLog\\s*\\.\\s*(?:[vdiew]|wtf)\\s*\\(|\\bTimber\\s*\\.|\\b(?:print|println|printf|printStackTrace)\\s*\\()")
        check(sources.none { logger.containsMatchIn(it.readText()) }) {
            "Production sources must not log private call data or exception messages."
        }
    }
}
tasks.matching { it.name == "preBuild" || it.name == "testDebugUnitTest" }.configureEach {
    dependsOn(checkPrivateLogging)
}

tasks.withType<Test>().configureEach {
    providers.environmentVariable("CALLSCRIBE_ENHANCE_INPUT").orNull?.let { input ->
        inputs.file(input)
        outputs.upToDateWhen { false }
        testLogging.showStandardStreams = true
    }
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showCauses = true
        showStackTraces = true
    }
}
