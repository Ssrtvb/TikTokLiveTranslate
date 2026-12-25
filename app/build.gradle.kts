import java.util.Base64
import java.util.Properties
import org.gradle.api.tasks.testing.Test

plugins {
    alias(libs.plugins.android.application)
}

// Keep release credentials outside the checkout. Without this environment variable,
// assembleRelease produces an unsigned APK that the builder can sign separately.
val releaseSigning = System.getenv("TLT_SIGNING_PROPERTIES")?.let { path ->
    Properties().apply { file(path).inputStream().use { load(it) } }
}

android {
    namespace = "com.ssrtvb.tiktoklivetranslate"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.ssrtvb.tiktoklivetranslate"
        minSdk = 27
        targetSdk = 36
        versionCode = 15
        versionName = "1.2.2"

        // The injected module runs with TikTok's resources. Keep the short synthetic
        // “Hello everyone” sample in the module DEX so both loaders can run the probe.
        val probe = providers.fileContents(layout.projectDirectory.file("samples/hello-everyone.wav")).asBytes.get()
        buildConfigField("String", "SPEECH_SAMPLE", "\"${Base64.getEncoder().encodeToString(probe)}\"")
        testInstrumentationRunner = "com.ssrtvb.tiktoklivetranslate.LiveTranslationInstrumentation"
    }
    buildFeatures {
        buildConfig = true
    }
    androidResources {
        // UI strings live in code; only the LSPosed description is localized as a resource.
        localeFilters += listOf("en", "zh")
    }

    signingConfigs {
        if (releaseSigning != null) {
            create("official") {
                storeFile = file(requireNotNull(releaseSigning.getProperty("storeFile")))
                storePassword = requireNotNull(releaseSigning.getProperty("storePassword"))
                keyAlias = requireNotNull(releaseSigning.getProperty("keyAlias"))
                keyPassword = requireNotNull(releaseSigning.getProperty("keyPassword"))
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (releaseSigning != null) signingConfig = signingConfigs.getByName("official")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    packaging {
        // META-INF/xposed/* is the modern module descriptor and must stay in the APK.
        resources.excludes += listOf("META-INF/*", "META-INF/androidx/**", "META-INF/com/**", "kotlin/**", "**.properties")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    lint {
        // ModSettingsActivity is created by the hook inside TikTok, not from this manifest.
        disable += "Instantiatable"
    }
}

dependencies {
    testImplementation(libs.junit)
    testImplementation("org.json:json:20240303")
    compileOnly(libs.libxposed.api)
    compileOnly(files("libs/xposed-api-82.jar"))
}

tasks.withType<Test>().configureEach {
    if (providers.gradleProperty("skipRetryTests").orNull == "true") {
        filter {
            excludeTestsMatching("*Retry*")
            excludeTestsMatching("*retry*")
            excludeTestsMatching("*Retried*")
        }
    }
}
