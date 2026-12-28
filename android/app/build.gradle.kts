plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.nativeguide"
    compileSdk = 35

    defaultConfig {
        applicationId = "in.nativeguide.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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

    testOptions {
        unitTests.all { it.useJUnitPlatform() }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// Repository files that unit tests read through `repo.dir`. A test that reads another one must add it
// here, or a change to that file can leave the test task UP-TO-DATE or FROM-CACHE and unchecked.
val repoFilesReadByTests = listOf(
    "android/app/src/main/AndroidManifest.xml",
    "android/app/src/main/res/xml/network_security_config.xml",
    "android/app/src/debug/res/xml/network_security_config.xml",
    "android/app/src/main/res/xml/data_extraction_rules.xml",
    "android/app/src/main/res/xml/accessibility_service_config.xml",
    "android/app/src/main/res/values/strings.xml",
    "android/app/src/main/res/values/ic_launcher_colors.xml",
    "android/app/src/main/res/drawable/ic_brand_mark.xml",
    "android/app/src/main/res/drawable/ic_launcher_foreground.xml",
    "android/app/src/main/res/drawable/ic_launcher_monochrome.xml",
    "android/app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml",
    "android/app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml",
    "shared/contract/examples/step-response.json",
    "shared/contract/examples/transcribe-response.json",
    "shared/contract/examples/otp-cases.json",
    "android/app/src/main/assets/denylist.txt",
    "backend/src/nativeguide/domain/denylist.txt",
)

tasks.withType<Test> {
    val repoDir = rootDir.resolve("..")
    systemProperty("repo.dir", repoDir.absolutePath)
    inputs.files(repoFilesReadByTests.map { repoDir.resolve(it) })
        .withPropertyName("repoFilesReadByTests")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}

dependencies {
    implementation(project(":core"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.activity.compose)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.okhttp)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.okhttp.mockwebserver)
}
