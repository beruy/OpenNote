import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val openNoteDebugKeystore = providers.fileContents(rootProject.layout.projectDirectory.file("local.properties"))
    .asText.orNull?.let { contents ->
        Properties().apply { load(contents.reader()) }.getProperty("opennote.debugKeystore")
    }

android {
    namespace = "com.opennote.app"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.opennote.app"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    val openNoteDebugSigning = openNoteDebugKeystore?.let { path ->
        signingConfigs.create("openNoteDebug") {
            storeFile = rootProject.file(path)
            // Use the Android debug keystore credentials for this local copy.
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            openNoteDebugSigning?.let { signingConfig = it }
        }
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(libs.pdfbox.android)
    // Keep the PDF parser's cryptography dependencies on the same maintained release.
    implementation(libs.bouncycastle.pkix)
    implementation(libs.bouncycastle.provider)
    implementation(libs.bouncycastle.util)
    implementation(libs.androidx.exifinterface)
    implementation(libs.mlkit.document.scanner)
    implementation(libs.mlkit.text.recognition)
    // Handwriting to text from the pen strokes themselves (the language model downloads once, then works offline).
    implementation(libs.mlkit.digital.ink)
    // "Remove background" for pictures (subject segmentation; Google Play services provides the model).
    implementation(libs.mlkit.subject.segmentation)
    // Google Drive sync: sign-in/authorization only; Drive itself is called over plain HTTPS.
    implementation(libs.google.auth)
    // Handwritten formulas to LaTeX on the device (Pix2Text-MFR model, downloaded once) and LaTeX typesetting.
    implementation(libs.onnxruntime.android)
    implementation(libs.jlatexmath.android)
    // The reader's Kokoro-82M read-aloud voice on the tablet (MediaPipe text-to-speech task).
    implementation(libs.mediapipe.tasks.audio)
    // QR codes for shared links.
    implementation(libs.zxing)
    // Renders Claude Haiku drawings (SVG) to pictures; Apache-2.0.
    implementation(libs.androidsvg)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    testImplementation(libs.junit)
    // Real org.json for JVM unit tests (android.jar only has stubs).
    testImplementation(libs.json)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
