import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// One version for the whole repository: the daemon's package.json, which a release tag must match.
val kiteVersion: String = providers.fileContents(rootProject.layout.projectDirectory.file("../daemon/package.json")).asText
    .map { Regex("\"version\"\\s*:\\s*\"(\\d+\\.\\d+\\.\\d+)\"").find(it)?.groupValues?.get(1) ?: error("no version in daemon/package.json") }
    .get()

android {
    namespace = "io.github.zhan9san.kite"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.zhan9san.kite"
        minSdk = 26
        targetSdk = 36
        val (major, minor, patch) = kiteVersion.split(".").map(String::toInt)
        versionCode = major * 1_000_000 + minor * 1_000 + patch
        versionName = kiteVersion
    }

    // Kite's release key. On the Mac it is ~/.android/kite-release.p12, with its password in the
    // login Keychain; the Release workflow gets both from repository secrets.
    val releaseKeystore = providers.environmentVariable("KITE_KEYSTORE").orNull
    signingConfigs {
        create("release") {
            if (releaseKeystore != null) {
                storeFile = file(releaseKeystore)
                storePassword = providers.environmentVariable("KITE_KEYSTORE_PASSWORD").get()
                keyAlias = "kite"
                keyPassword = storePassword
                storeType = "pkcs12"
            }
        }
    }

    buildTypes {
        debug {
            // A separate app, so a debug build signed with the debug key installs next to a release.
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = false
            // Without KITE_KEYSTORE the release APK comes out unsigned.
            if (releaseKeystore != null) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.code.scanner)
    implementation(libs.commonmark)
    implementation(libs.commonmark.autolink)
    implementation(libs.commonmark.strikethrough)
    implementation(libs.commonmark.tables)
    implementation(libs.commonmark.task.list)
    implementation(libs.tailcat)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

// LiveDaemonTest runs only with -Pkite.pairLink=<the link kite pair prints>, against a real daemon.
tasks.withType<Test>().configureEach {
    systemProperty("kite.pairLink", providers.gradleProperty("kite.pairLink").orElse("").get())
}
