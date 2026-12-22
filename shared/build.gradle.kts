import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
    alias(libs.plugins.aboutLibraries)
}

kotlin {
    jvmToolchain(17)
    androidTarget {
        @OptIn(ExperimentalKotlinGradlePluginApi::class)
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    // Declared so commonMain stays honest about platform leakage.
    // There is no iosApp/ yet — see CLAUDE.md § "Platform boundary".
    // iosX64()
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.compose.material3.navigation.suite)
            implementation(libs.compose.material3.adaptive.layout)
            implementation(libs.compose.material3.adaptive.navigation)
            implementation(libs.compose.navigationevent)
            implementation(compose.components.resources)
            implementation(libs.aboutlibraries.compose.m3)
            implementation(libs.koalaplot.core)
            implementation(libs.drafter)

            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.datetime)
            implementation(libs.androidx.lifecycle.viewmodel)
            implementation(libs.androidx.lifecycle.runtime.compose)
            implementation(libs.androidx.navigation.compose)
            implementation(libs.room.runtime)
            implementation(libs.sqlite.bundled)
            implementation(libs.datastore.preferences)
            implementation(libs.koin.core)
            implementation(libs.koin.compose.viewmodel)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
        androidMain.dependencies {
            implementation(libs.sqlcipher)
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.navigationevent)
            implementation(compose.preview)
            implementation(libs.koin.android)
            implementation(libs.sentry.android)
            implementation(libs.tesseract4android)
        }
        androidUnitTest.dependencies {
            implementation(libs.robolectric)
            implementation(libs.androidx.test.core)
            implementation(libs.sqlite.framework)
        }
        androidInstrumentedTest.dependencies {
            implementation(kotlin("test"))
            implementation("androidx.compose.ui:ui-test-junit4:1.13.0-beta02")
            implementation("androidx.test.ext:junit:1.3.0")
        }
    }
}

room {
    schemaDirectory("$projectDir/schemas")
}

aboutLibraries {
    // Tesseract4Android's POM declares no license; the custom definition supplies it.
    collect { configPath = file("aboutlibraries") }
    export {
        outputFile = file("src/commonMain/composeResources/files/aboutlibraries.json")
        variant = "release"
    }
}

// exportLibraryDefinitions writes into composeResources; Gradle 9 rejects the implicit dependency.
tasks.configureEach {
    if (name.startsWith("copyNonXmlValueResources")) {
        dependsOn("exportLibraryDefinitions")
    }
}

dependencies {
    add("debugImplementation", "androidx.compose.ui:ui-test-manifest:1.13.0-beta02")
    // Room's KSP processor must be added for every target that uses the DB.
    add("kspAndroid", libs.room.compiler)
    // add("kspIosX64", libs.room.compiler)
    add("kspIosArm64", libs.room.compiler)
    add("kspIosSimulatorArm64", libs.room.compiler)
}

android {
    namespace = "ph.notifly.shared"
    compileSdk = libs.versions.compileSdk.get().toInt()
    compileSdkMinor = libs.versions.compileSdkMinor.get().toInt()
    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    // openFd (used to size-check the bundled model copy) fails on compressed assets.
    androidResources { noCompress += "traineddata" }
    lint { ignoreTestSources = true }
    testOptions {
        targetSdk = libs.versions.targetSdk.get().toInt()
        unitTests.isIncludeAndroidResources = true
        managedDevices {
            localDevices {
                create("pixelApi37") {
                    device = "Pixel 9"
                    apiLevel = 37
                    systemImageSource = "google"
                }
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
