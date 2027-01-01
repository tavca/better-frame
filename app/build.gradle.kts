import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// Optional release signing: create keystore.properties (not in git) with
// storeFile, storePassword, keyAlias, keyPassword.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

// Built-in updater: on for the APKs on the release page, off for app stores (Google Play does
// not allow apps to install updates themselves). Set betterframe.selfUpdate=false in
// gradle.properties, or pass -Pbetterframe.selfUpdate=false, to build without it.
val selfUpdate = (findProperty("betterframe.selfUpdate") as String? ?: "true").toBoolean()
// Where the updater looks: a GitHub "latest release" API URL, or a compatible one (Forgejo, Gitea).
val updateUrl = findProperty("betterframe.updateUrl") as String? ?: ""

android {
    namespace = "io.github.tavca.betterframe"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.tavca.betterframe"
        minSdk = 21
        targetSdk = 35
        versionCode = 13
        versionName = "0.11.0"
        vectorDrawables.useSupportLibrary = false
        buildConfigField("boolean", "SELF_UPDATE", (selfUpdate && updateUrl.isNotBlank()).toString())
        buildConfigField("String", "UPDATE_URL", "\"$updateUrl\"")
    }

    // The updater's permissions and receiver live in their own manifest, merged only when it is on.
    if (selfUpdate && updateUrl.isNotBlank()) {
        sourceSets.getByName("debug").manifest.srcFile("src/updater/AndroidManifest.xml")
        sourceSets.getByName("release").manifest.srcFile("src/updater/AndroidManifest.xml")
    }

    signingConfigs {
        if (keystoreProps.isNotEmpty()) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    // Two editions of the same app; one installs over the other and keeps the albums.
    flavorDimensions += "edition"
    productFlavors {
        // For phones, tablets and TVs.
        create("standard") {
            dimension = "edition"
            isDefault = true
            buildConfigField("boolean", "NAV_BUTTON", "false")
        }
        // For picture frames without navigation buttons: adds the floating Back/Home button. It is an
        // accessibility service, and Play Protect blocks downloaded apps that have one.
        create("backbutton") {
            dimension = "edition"
            buildConfigField("boolean", "NAV_BUTTON", "true")
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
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
    androidResources {
        // Lists the translations for Android 13's per-app language setting.
        generateLocaleConfig = true
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.maxHeapSize = "2g"
            it.systemProperty("robolectric.graphicsMode", "NATIVE")
            // Optional: where Robolectric downloads Android runtime jars (e.g. a Maven Central mirror).
            (project.findProperty("robolectricRepoUrl") as String?)?.let { url ->
                it.systemProperty("robolectric.dependency.repo.url", url)
            }
            // Optional: a folder of photos for the README's screenshots (see ReadmeScreenshots).
            (project.findProperty("demoPhotos") as String?)?.let { dir ->
                it.systemProperty("demoPhotos", dir)
                it.inputs.dir(dir)
            }
        }
    }
    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/versions/9/previous-compilation-data.bin")
    }
    lint {
        // TV and frame devices do not all have a touchscreen; the manifest declares that.
        abortOnError = true
        warningsAsErrors = false
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.datastore.preferences)
    implementation(libs.work.runtime.ktx)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.webkit)

    testImplementation(libs.junit)
    testImplementation(libs.kxml2)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.junit)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.work.testing)
    debugImplementation(libs.compose.ui.test.manifest)
}
