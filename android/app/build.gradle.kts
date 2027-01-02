import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// Public client settings. Forks can point the app at their own backend here or with environment variables.
val backend = Properties().apply { rootProject.file("backend.properties").inputStream().use(::load) }
fun setting(name: String) = (System.getenv(name) ?: backend.getProperty(name, "")).trim()

val release = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use(::load)
}
fun signing(name: String): String? = System.getenv(name) ?: release.getProperty(name)

android {
    packaging.resources.merges += setOf("META-INF/CONTRIBUTORS.md", "META-INF/LICENSE.md", "META-INF/NOTICE.md")
    namespace = "app.stratos"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "app.stratos.player"
        minSdk = 26
        targetSdk = 37
        versionCode = (System.getenv("VERSION_CODE") ?: "1").toInt()
        versionName = System.getenv("VERSION_NAME") ?: "0.0.1"
        buildConfigField("String", "SITE_URL", "\"${setting("SITE_URL")}\"")
        // Links to the site open in the app. A build without one gets a name that can't exist.
        manifestPlaceholders["siteHost"] = setting("SITE_URL").substringAfter("://").substringBefore('/').substringBefore(':').ifEmpty { "stratos.invalid" }
        buildConfigField("String", "REPO", "\"${setting("REPO")}\"")
    }

    signingConfigs {
        if (signing("KEYSTORE_FILE") != null) create("release") {
            storeFile = file(signing("KEYSTORE_FILE")!!)
            storePassword = signing("KEYSTORE_PASSWORD")
            keyAlias = "stratos"
            keyPassword = signing("KEYSTORE_PASSWORD")
        }
    }

    buildTypes {
        debug { applicationIdSuffix = ".debug" }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.navigation.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.core.ktx)
    implementation(libs.work.runtime)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.hls)
    implementation("com.atilika.kuromoji:kuromoji-ipadic:0.9.0")
    implementation(libs.media3.session)
    implementation(libs.media3.okhttp)
    implementation("com.google.android.gms:play-services-cast-framework:23.0.0")
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.coil.compose)
    implementation(libs.coil.okhttp)
    testImplementation(libs.junit)
}
