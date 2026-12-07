import org.gradle.api.file.ConfigurableFileCollection
import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val supportedAbis = setOf("arm64-v8a")

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.isFile) {
        keystorePropsFile.inputStream().use(::load)
    }
}
val releaseStoreFilePath = providers.environmentVariable("REPKG_ANDROID_KEYSTORE_PATH")
    .orElse(providers.provider { keystoreProps.getProperty("storeFile") })
    .orNull
    ?.takeIf { it.isNotBlank() }
val releaseStorePassword = providers.environmentVariable("REPKG_ANDROID_KEYSTORE_PASSWORD")
    .orElse(providers.provider { keystoreProps.getProperty("storePassword") })
    .orNull
    ?.takeIf { it.isNotBlank() }
val releaseKeyAlias = providers.environmentVariable("REPKG_ANDROID_KEY_ALIAS")
    .orElse(providers.provider { keystoreProps.getProperty("keyAlias") })
    .orNull
    ?.takeIf { it.isNotBlank() }
val releaseKeyPassword = providers.environmentVariable("REPKG_ANDROID_KEY_PASSWORD")
    .orElse(providers.provider { keystoreProps.getProperty("keyPassword") })
    .orNull
    ?.takeIf { it.isNotBlank() }
val releaseKeystoreFile = releaseStoreFilePath?.let { path ->
    val candidate = File(path)
    if (candidate.isAbsolute) candidate else rootProject.file(path)
}
val hasReleaseSigning = releaseKeystoreFile != null &&
    releaseKeystoreFile.isFile &&
    releaseStorePassword != null &&
    releaseKeyAlias != null &&
    releaseKeyPassword != null

android {
    namespace = "com.naihe.repkggui"
    compileSdk {
        version = release(37)
    }
    buildToolsVersion = "37.0.0"
    ndkVersion = providers.gradleProperty("repkgNdkVersion").orElse("27.2.12479018").get()

    defaultConfig {
        applicationId = "com.naihe.repkggui"
        minSdk = 31
        targetSdk = 37
        versionCode = 3
        versionName = "1.3.0"

        ndk {
            abiFilters += supportedAbis
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            vcsInfo.include = false
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
        aidl = true
    }

    packaging {
        resources {
            excludes += arrayOf(
                "META-INF/*.version",
                "META-INF/**/LICENSE.txt",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*"
            )
        }
        jniLibs {
            useLegacyPackaging = false
        }
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.documentfile)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.kyant.backdrop)
    implementation(libs.kyant.shapes)
    implementation(libs.libsu.core)
    implementation(libs.libsu.service)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

abstract class VerifyAndroidNativeLibraries : DefaultTask() {
    @get:InputFiles
    abstract val libraries: ConfigurableFileCollection

    @TaskAction
    fun verify() {
        libraries.files.forEach { library ->
            check(library.isFile && library.length() > 0) {
                "Missing or empty JNI library: $library. Run android/build-android.ps1."
            }
        }
    }
}

val verifyAndroidNativeLibraries by tasks.registering(VerifyAndroidNativeLibraries::class) {
    libraries.from(supportedAbis.map { abi ->
        layout.projectDirectory.file("src/main/jniLibs/$abi/librepkg_android.so")
    })
}

tasks.matching { it.name.matches(Regex("merge.+JniLibFolders")) }.configureEach {
    dependsOn(verifyAndroidNativeLibraries)
}
