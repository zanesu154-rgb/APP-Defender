import java.util.Base64

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "app.campussplit"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.campussplit"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }

    signingConfigs {
        create("release") {
            val encoded = System.getenv("KEYSTORE_BASE64")
            if (!encoded.isNullOrBlank()) {
                val decoded = layout.buildDirectory.file("ci-release.keystore").get().asFile
                decoded.parentFile.mkdirs()
                decoded.writeBytes(Base64.getDecoder().decode(encoded.trim()))
                storeFile = decoded
                storePassword = System.getenv("KEYSTORE_PASSWORD").orEmpty()
                keyAlias = System.getenv("KEY_ALIAS").orEmpty()
                keyPassword = System.getenv("KEY_PASSWORD").orEmpty()
            } else {
                // Dev fallback so assembleRelease is signed without GitHub secrets.
                // Not a production secret. See README.
                storeFile = rootProject.file("keystore/debug.keystore")
                storePassword = "android"
                keyAlias = "campussplit"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("release")
        }
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            useLegacyPackaging = true
        }
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

tasks.register<Exec>("fetchLibbox") {
    workingDir = rootProject.projectDir
    commandLine("bash", "${rootProject.projectDir}/scripts/fetch-libbox.sh")
}

tasks.named("preBuild").configure {
    dependsOn("fetchLibbox")
}

dependencies {
    implementation(libs.core.ktx)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.coroutines)
    implementation(libs.datastore)
    implementation(libs.serialization.json)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // libbox.aar is gitignored. scripts/fetch-libbox.sh (preBuild) downloads the
    // sing-box 1.14.6 Android gomobile archive. Official SagerNet/sing-box
    // GitHub Releases do not attach libbox.aar; the pinned URL is in the script
    // and README.
    implementation(files("libs/libbox.aar"))

    testImplementation(libs.junit)
    testImplementation(libs.serialization.json)
}
