import java.io.File
import java.net.URI
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val configuredOrigin = providers.gradleProperty("tuivozApiBaseUrl").orNull
    ?: providers.environmentVariable("TUIVOZ_API_BASE_URL").orNull
    ?: "https://tuivoz.vercel.app"
val parsedOrigin = try {
    URI(configuredOrigin)
} catch (_: java.net.URISyntaxException) {
    throw GradleException("Invalid tuivozApiBaseUrl origin")
}
if (parsedOrigin.scheme !in setOf("http", "https") || parsedOrigin.host.isNullOrBlank() || parsedOrigin.rawPath.orEmpty().isNotEmpty() || parsedOrigin.rawQuery != null || parsedOrigin.rawFragment != null || parsedOrigin.userInfo != null) {
    throw GradleException("tuivozApiBaseUrl must be an http(s) origin without path, query, fragment, or user information")
}
val apiHost = parsedOrigin.host.lowercase()
val authority = parsedOrigin.rawAuthority
if (!apiHost.matches(Regex("[a-z0-9.-]+")) || apiHost.endsWith('.') || authority.endsWith(':') ||
    parsedOrigin.port !in -1..65535 || parsedOrigin.port == 0
) {
    throw GradleException("tuivozApiBaseUrl must have a valid host and port")
}
val defaultPort = if (parsedOrigin.scheme == "https") 443 else 80
val apiOrigin = "${parsedOrigin.scheme}://$apiHost" +
    if (parsedOrigin.port == -1 || parsedOrigin.port == defaultPort) "" else ":${parsedOrigin.port}"
if (parsedOrigin.scheme != "https" && gradle.startParameter.taskNames.any { it.contains("release", ignoreCase = true) }) {
    throw GradleException("Release variants require an HTTPS tuivozApiBaseUrl")
}
if (parsedOrigin.scheme != "https" && gradle.startParameter.taskNames.any { it.contains("perf", ignoreCase = true) }) {
    throw GradleException("Perf variants require an HTTPS tuivozApiBaseUrl")
}

val releaseSigningFile = File(System.getProperty("user.home"), ".android/tuivoz-release-signing.properties")
val releaseSigning = Properties().apply {
    if (releaseSigningFile.isFile) releaseSigningFile.inputStream().use { load(it) }
}
val hasReleaseSigning = releaseSigningFile.isFile &&
    listOf("storeFile", "storePassword", "keyAlias", "keyPassword").all {
        !releaseSigning.getProperty(it).isNullOrBlank()
    }

android {
    namespace = "vn.tuivoz.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "vn.tuivoz.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0-beta.1"
        buildConfigField("String", "TUIVOZ_API_BASE_URL", "\"${apiOrigin}\"")
        manifestPlaceholders["apiHost"] = apiHost
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true; buildConfig = true }
    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = File(releaseSigning.getProperty("storeFile"))
                storePassword = releaseSigning.getProperty("storePassword")
                keyAlias = releaseSigning.getProperty("keyAlias")
                keyPassword = releaseSigning.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        debug { manifestPlaceholders["usesCleartextTraffic"] = "true"; manifestPlaceholders["appAuthRedirectScheme"] = "vozma26" }
        release {
            manifestPlaceholders["usesCleartextTraffic"] = "false"; manifestPlaceholders["appAuthRedirectScheme"] = "vozma26"
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("release")
        }
        create("perf") {
            initWith(getByName("release"))
            isDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".perf"
            matchingFallbacks += "release"
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencyLocking {
    lockMode.set(LockMode.STRICT)
}

configurations.matching {
    it.name.endsWith("CompileClasspath") || it.name.endsWith("RuntimeClasspath")
}.configureEach {
    resolutionStrategy.activateDependencyLocking()
}

androidComponents {
    beforeVariants(selector().all()) { variant ->
        // Aggregate tasks must not produce any non-debug APK for a cleartext origin.
        if (parsedOrigin.scheme == "http" && variant.buildType != "debug") variant.enable = false
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.bundles.compose)
    implementation(libs.lifecycle.runtime)
    implementation(libs.okhttp)
    implementation(libs.serialization.json)
    implementation(libs.coroutines.android)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.datastore)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.coil.network)
    implementation(libs.appauth)
    implementation(libs.security.crypto)
    implementation(libs.core.ktx)
    implementation(libs.browser)
    debugImplementation(libs.compose.tooling)
    testImplementation(libs.junit)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.okhttp.tls)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.test)
    debugImplementation(libs.compose.test.manifest)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.junit)
}
