plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// Optional: build the qpdf "Optimize structure" step. Off by default; see docs/QPDF.md.
val withQpdf = (project.findProperty("litepdf.qpdf") as String?) == "true"

android {
    namespace = "app.litepdf"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.litepdf"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Phones only: drops emulator (x86) native libraries to keep the APK small.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        if (withQpdf) {
            externalNativeBuild { cmake { arguments += listOf("-DANDROID_STL=c++_shared") } }
        }
    }

    flavorDimensions += "engine"
    productFlavors {
        // Default engine: PDFium (BSD-3/Apache-2.0). This is the build you should ship.
        create("pdfium") {
            dimension = "engine"
            isDefault = true
        }
        // Optional engine: MuPDF. MuPDF is AGPL-3.0: if you distribute this flavor,
        // the whole app must be released under the AGPL (or buy an Artifex license).
        create("mupdf") {
            dimension = "engine"
            applicationIdSuffix = ".mupdf"
            versionNameSuffix = "-mupdf"
        }
    }

    if (withQpdf) {
        externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*",
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
            )
        }
    }
    testOptions { unitTests.isReturnDefaultValues = true }
}

kotlin {
    jvmToolchain(17)
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.work.runtime.ktx)
    implementation(libs.datastore.preferences)
    implementation(libs.pdfium.android)
    implementation(libs.pdfbox.android)
    implementation(libs.mlkit.text)
    implementation(libs.jsoup)
    "mupdfImplementation"("com.artifex.mupdf:fitz:1.24.10")

    testImplementation(libs.junit)
}
