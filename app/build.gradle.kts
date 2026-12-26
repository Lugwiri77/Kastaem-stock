import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.kastaem.stock"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.kastaem.stock"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Where the scanner talks to.
        //
        // A build-time constant rather than a hard-coded string, because a stock device is
        // set up once and handed over: there is nobody in the storeroom to edit a server
        // address, and a wrong one looks exactly like a broken scanner.
        //
        // Three ways to set it, most specific first:
        //
        //   -PkastaemApiBaseUrl=https://api.kastaem.com   a full URL, for a real build
        //   -PapiDevHost=192.168.1.20                     just the machine, for testing
        //   (nothing)                                     10.0.2.2, the emulator's host
        //
        // `apiDevHost` exists because that is what you actually have while testing: an IP
        // read off `ifconfig`, changing every time the laptop joins a different network.
        // Port 8000 is appended unless one is given.
        buildConfigField("String", "API_BASE_URL", "\"${resolveApiBaseUrl(project)}\"")
    }

    // Signing, read from a file that is never committed.
    //
    // `keystore.properties` sits beside this project and is listed in .gitignore. Without
    // it the release build still assembles — unsigned — so a clone can be built by
    // somebody who has no business holding the signing key.
    signingConfigs {
        val keystoreProperties = Properties().apply {
            val file = rootProject.file("keystore.properties")
            if (file.exists()) file.inputStream().use { load(it) }
        }

        if (keystoreProperties.getProperty("storeFile") != null) {
            create("release") {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
            signingConfig = signingConfigs.findByName("release")

            // A stock device is handed over with the server baked in, so a release build
            // that quietly used the emulator's address would be useless in the field.
            if (project.findProperty("kastaemApiBaseUrl") == null &&
                project.findProperty("apiDevHost") == null
            ) {
                logger.warn(
                    "kastaem-stock: release build has no kastaemApiBaseUrl — " +
                        "it will point at http://10.0.2.2:8000, which reaches nothing " +
                        "outside an emulator."
                )
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)

    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.retrofit)
    implementation(libs.retrofit.gson)
    implementation(libs.gson)

    implementation(libs.androidx.datastore.preferences)

    // The camera scanner, as in Kastaem Guard: CameraX + ZXing (here for product barcodes,
    // EAN/UPC and Code 128, as well as QR).
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.zxing.core)
    implementation(libs.accompanist.permissions)

    implementation(libs.timber)

    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}


/**
 * Works out the server address this APK is compiled against.
 *
 * Kept out of `defaultConfig` so the precedence is readable in one place rather than
 * spread across a chain of Elvis operators inside a string template.
 */
fun resolveApiBaseUrl(project: org.gradle.api.Project): String {
    (project.findProperty("kastaemApiBaseUrl") as String?)
        ?.takeIf { it.isNotBlank() }
        ?.let { return it.trimEnd('/') }

    val devHost = (project.findProperty("apiDevHost") as String?)?.trim()?.trimEnd('/')
    if (!devHost.isNullOrBlank()) {
        val withScheme =
            if (devHost.startsWith("http://") || devHost.startsWith("https://")) devHost
            else "http://$devHost"
        val hasPort = withScheme.substringAfter("://").substringBefore('/').contains(':')
        return if (hasPort) withScheme else "$withScheme:8000"
    }

    // The emulator's view of the machine running it.
    return "http://10.0.2.2:8000"
}
