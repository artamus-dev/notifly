plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.kotlinAndroid)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.sentry)
}

fun gitValue(vararg args: String): String = try {
    providers.exec {
        workingDir(rootProject.projectDir)
        commandLine("git", *args)
        isIgnoreExitValue = true
    }.standardOutput.asText.get().trim()
} catch (_: Exception) {
    ""
}

val sourceRef = (providers.environmentVariable("NOTIFLY_SOURCE_REF")
    .orElse(providers.environmentVariable("GITHUB_HEAD_REF").filter { it.isNotBlank() })
    .orElse(providers.environmentVariable("GITHUB_REF_NAME"))
    .orElse(providers.environmentVariable("CI_COMMIT_REF_NAME"))
    .orElse(providers.environmentVariable("BUILD_SOURCEBRANCHNAME"))
    .orNull ?: gitValue("symbolic-ref", "--quiet", "--short", "HEAD").ifBlank {
        if (gitValue("rev-parse", "--verify", "HEAD").isNotBlank()) "detached" else "unknown"
    }).ifBlank { "unknown" }.removePrefix("refs/heads/")
val sourceSha = gitValue("rev-parse", "--verify", "HEAD").take(7).ifBlank { "unknown" }
val releaseVersion = providers.environmentVariable("NOTIFLY_VERSION").orNull
    ?: gitValue("describe", "--tags", "--exact-match", "--match", "v[0-9]*", "HEAD")
        .ifBlank { rootProject.file("VERSION").readText().trim() }
require(Regex("v?\\d+\\.\\d+\\.\\d+(?:-[0-9A-Za-z.-]+)?(?:\\+[0-9A-Za-z.-]+)?").matches(releaseVersion)) {
    "Invalid release version: $releaseVersion"
}
fun buildStringLiteral(value: String) = "\"${value.replace("\\", "\\\\").replace("\"", "\\\"")}\""

android {
    namespace = "ph.notifly.android"
    // The app's packaging decides compression, not the library's; the OCR model copy needs openFd.
    androidResources { noCompress += "traineddata" }
    compileSdk = libs.versions.compileSdk.get().toInt()
    compileSdkMinor = libs.versions.compileSdkMinor.get().toInt()

    buildFeatures { buildConfig = true }

    defaultConfig {
        applicationId = "ph.notifly.android"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = releaseVersion.removePrefix("v")
        buildConfigField("String", "SOURCE_REF", buildStringLiteral(sourceRef))
        buildConfigField("String", "SOURCE_SHA", buildStringLiteral(sourceSha))
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        val sentryDsn = providers.gradleProperty("sentryDsn")
            .orElse(providers.environmentVariable("SENTRY_DSN"))
            .getOrElse("")
        buildConfigField("String", "SENTRY_DSN",
            "\"$sentryDsn\"")
    }

    val signingValues = listOf(
        "notiflyKeystoreFile" to "KEYSTORE_FILE",
        "notiflyKeystorePassword" to "KEYSTORE_PASSWORD",
        "notiflyKeyAlias" to "KEY_ALIAS",
        "notiflyKeyPassword" to "KEY_PASSWORD",
    ).map { (property, env) ->
        providers.gradleProperty(property).orElse(providers.environmentVariable(env)).orNull
    }
    if (signingValues.all { it != null }) {
        signingConfigs.create("release") {
            storeFile = file(signingValues[0]!!)
            storePassword = signingValues[1]
            keyAlias = signingValues[2]
            keyPassword = signingValues[3]
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            manifestPlaceholders["sentryEnvironment"] = "debug"
        }
        release {
            manifestPlaceholders["sentryEnvironment"] = "production"
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        jvmToolchain(17)
    }

    sourceSets["main"].java.srcDirs("src/main/kotlin")
    testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
    implementation(project(":shared"))
    implementation(compose.runtime)
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.biometric)
    implementation(libs.kotlinx.datetime)
    implementation(libs.koin.android)
    implementation(libs.glance.appwidget)
    implementation(libs.glance.material3)
    testImplementation(kotlin("test"))
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
}


sentry {
    autoInstallation { enabled = false }
    tracingInstrumentation { enabled = false }
    autoUploadProguardMapping = providers.environmentVariable("SENTRY_AUTH_TOKEN")
        .map { it.isNotBlank() }.getOrElse(false)
    includeProguardMapping = true
    includeSourceContext = false
    telemetry = false
    org = providers.environmentVariable("SENTRY_ORG").getOrElse("kryoware")
    projectName = providers.environmentVariable("SENTRY_PROJECT").getOrElse("fundflow-android")
}
