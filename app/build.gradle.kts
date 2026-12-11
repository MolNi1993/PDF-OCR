import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

/** Liest eine .properties-Datei (UTF-8), falls vorhanden. */
fun props(path: String): Properties = Properties().apply {
    val f = rootProject.file(path)
    if (f.exists()) f.reader(Charsets.UTF_8).use { load(it) }
}

// Private Angaben (App-Kennung der installierten Vorversion, Name, OCR-Voreinstellung).
// Die Datei ist per .gitignore ausgeschlossen und fehlt im öffentlichen Quellcode.
val privateFlavor = props("private-flavor.properties")
// Signaturschlüssel liegen NICHT im Quellcode, sondern im Ordner „Signaturschluessel“ (per .gitignore ausgeschlossen).
val privatSigning = props("Signaturschluessel/privat.properties")
val githubSigning = props("Signaturschluessel/github.properties")

android {
    namespace = "app.pdfocr"
    compileSdk = 36

    defaultConfig {
        minSdk = 29
        targetSdk = 35
        versionCode = 3
        versionName = "3.0.0"
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    signingConfigs {
        fun Properties.toSigning(name: String) = if (getProperty("storeFile") == null) null else create(name) {
            storeFile = rootProject.file(getProperty("storeFile"))
            storePassword = getProperty("storePassword")
            keyAlias = getProperty("keyAlias")
            keyPassword = getProperty("keyPassword")
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
        privatSigning.toSigning("privat")
        githubSigning.toSigning("github")
    }

    flavorDimensions += "edition"
    productFlavors {
        create("privat") {
            dimension = "edition"
            applicationId = privateFlavor.getProperty("applicationId", "app.pdfocr.privat")
            resValue("string", "app_name", privateFlavor.getProperty("appName", "PDF → OCR (privat)"))
            buildConfigField("String", "DEFAULT_UI_LANG", "\"de\"")
            buildConfigField("boolean", "LANGUAGE_PICKER_ON_FIRST_START", "false")
            buildConfigField("String", "DEFAULT_OCR_LANGS", "\"" + privateFlavor.getProperty("ocrLanguages", "") + "\"")
            signingConfig = signingConfigs.findByName("privat") ?: signingConfigs.getByName("debug")
        }
        create("github") {
            dimension = "edition"
            applicationId = "app.pdfocr"
            resValue("string", "app_name", "PDF → OCR")
            buildConfigField("String", "DEFAULT_UI_LANG", "\"en\"")
            buildConfigField("boolean", "LANGUAGE_PICKER_ON_FIRST_START", "true")
            buildConfigField("String", "DEFAULT_OCR_LANGS", "\"\"")
            signingConfig = signingConfigs.findByName("github") ?: signingConfigs.getByName("debug")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    androidResources {
        // Sprachmodelle unkomprimiert ablegen: schnelleres Kopieren beim ersten Start
        noCompress += listOf("traineddata", "ttf")
        // Oberflächensprachen Deutsch (Standard), Englisch, Französisch – auch in den Android-Einstellungen wählbar
        generateLocaleConfig = true
        localeFilters += listOf("de", "en", "fr")
    }

    // Sprachen werden in der App umgeschaltet → bei App-Bundles nicht nach Sprache aufteilen
    bundle { language { enableSplit = false } }

    packaging {
        jniLibs { useLegacyPackaging = false }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "3g"
                it.systemProperty("robolectric.logging.enabled", "true")
                it.systemProperty("robolectric.dependency.repo.url", System.getenv("ROBOLECTRIC_REPO") ?: "https://maven-central.storage-download.googleapis.com/maven2/")
                it.systemProperty("robolectric.dependency.repo.id", "central-mirror")
                listOf("FIXTURES_DIR", "TESSDATA_DIR", "TEST_OUT_DIR", "FONT_FILE", "OCR_LANGS").forEach { k ->
                    System.getenv(k)?.let { v -> it.environment(k, v) }
                }
                it.testLogging { events("passed", "failed", "skipped"); showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
            }
        }
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation(files("libs/tesseract4android-4.9.0.aar"))
    implementation("androidx.annotation:annotation:1.9.1")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")

    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.2")
    implementation("androidx.preference:preference-ktx:1.2.1")
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16")
}
