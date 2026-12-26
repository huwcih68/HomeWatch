import java.net.URI
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

val configured = file("google-services.json").isFile
if (configured) apply(plugin = "com.google.gms.google-services")

val local = Properties().apply {
    rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}
val origin = (providers.environmentVariable("HOMEWATCH_API_URL").orNull
    ?: local.getProperty("HOMEWATCH_API_URL", "")).trim().removeSuffix("/")

// Android Studio installs the APK after Gradle returns. Start a bounded, host-only
// helper for Debug runs. No Firebase admin material is passed to Android.
val ideRun = providers.gradleProperty("android.injected.invoked.from.ide").orNull == "true"
val debugRegistration = local.getProperty("HOMEWATCH_DEBUG_REGISTRATION", "true") == "true"
val hasCredentials = rootProject.file("secrets/firebase.json").isFile ||
    providers.environmentVariable("GOOGLE_APPLICATION_CREDENTIALS").isPresent
if (configured && debugRegistration && hasCredentials && ideRun) {
    val adb = androidComponents.sdkComponents.adb
    val registerDebug = tasks.register<Exec>("registerDebugAppCheck") {
        dependsOn("packageDebug")
        workingDir(rootProject.projectDir)
        val node = local.getProperty("HOMEWATCH_NODE", "node")
        commandLine(node, "scripts/register-debug.mjs", "--launch", adb.get().asFile.absolutePath)
        isIgnoreExitValue = true
    }
    tasks.matching { it.name == "assembleDebug" || it.name == "installDebug" }.configureEach {
        dependsOn(registerDebug)
    }
}
require(origin.isEmpty() || runCatching {
    val uri = URI(origin)
    uri.scheme == "https" && uri.host != null && uri.rawUserInfo == null &&
        uri.rawPath.isEmpty() && uri.rawQuery == null && uri.rawFragment == null &&
        (uri.port == -1 || uri.port in 1..65535) && !origin.endsWith(":")
}.getOrDefault(false)) { "HOMEWATCH_API_URL phải có dạng https://api.example.org, không chứa đường dẫn hoặc thông tin đăng nhập." }

android {
    namespace = "vn.edu.course.follow"
    compileSdk = 37
    defaultConfig {
        applicationId = "vn.edu.course.follow"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("boolean", "FIREBASE_CONFIGURED", configured.toString())
        buildConfigField("String", "HOMEWATCH_API_URL", "\"$origin\"")
    }
    buildFeatures { compose = true; buildConfig = true }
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
}
dependencies {
    implementation(platform(libs.compose.bom))
    implementation(platform(libs.firebase.bom))
    implementation(libs.core)
    implementation(libs.activity)
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.compose.ui)
    implementation(libs.compose.material)
    implementation(libs.compose.icons)
    implementation(libs.firebase.auth)
    implementation(libs.okhttp)
    implementation(libs.firebase.messaging)
    implementation(libs.firebase.installations)
    implementation(libs.firebase.integrity)
    debugImplementation(libs.firebase.debug)
    implementation(libs.tasks)
    implementation(libs.hilt.runtime)
    ksp(libs.hilt.compiler)
    implementation(libs.location)
    implementation(libs.maplibre)
    implementation(libs.rtc)
    implementation(libs.qr)
    implementation(libs.scanner)
    testImplementation(libs.junit)
    testImplementation(libs.test.webserver)
    testImplementation(libs.test.tls)
    testImplementation(libs.test.json)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.test)
    androidTestImplementation(libs.android.test)
    androidTestImplementation(libs.android.runner)
    androidTestImplementation(libs.espresso)
    debugImplementation(libs.compose.manifest)
}
