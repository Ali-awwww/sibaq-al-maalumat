plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.kapt)
}

android {
    namespace = "com.sibaqalmaalumat.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.sibaqalmaalumat.app"
        minSdk = 24
        targetSdk = 36
        // SPEC §1.4: versionName restarts at 1.0.0 (native lineage),
        // versionCode continues from the web build (v1.5.23 = 32) so
        // installed devices accept the update.
        versionCode = 34
        versionName = "1.0.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Signing is provided ONLY by the publish flow via environment variables.
    // No keystore is committed or invented by the builder.
    signingConfigs {
        create("release") {
            val keystorePath = System.getenv("KEYSTORE_PATH")
            if (!keystorePath.isNullOrBlank()) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("STORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS") ?: "sibaq"
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Signed only when the publish flow provides a keystore; otherwise
            // the release APK stays unsigned (app-release-unsigned.apk) — an
            // assigned signingConfig with no storeFile fails packageRelease.
            if (!System.getenv("KEYSTORE_PATH").isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    kapt(libs.androidx.room.compiler)
    // Room 2.8.5's compiler ships kotlin-metadata-jvm 2.3.0, which cannot
    // read Kotlin 2.5.0 metadata (kapt fails with "maximum supported version
    // is 2.3.0"). Pin the newer metadata library on the processor classpath.
    kapt("org.jetbrains.kotlin:kotlin-metadata-jvm:2.5.0")

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.runner)
    // ui-test-junit4 is BOM-aligned (see BUILD-1.md: the skill's pinned
    // 1.7.0 conflicts with the current Compose BOM; the skill itself says
    // to keep the test version aligned with the BOM).
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.compose.ui.test.manifest)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling.preview)
}

// Screenshot tests run ONLY with -Dscreenshots=true (robolectric-screenshots skill).
tasks.withType<Test> {
    systemProperty("screenshots", System.getProperty("screenshots", "false"))
    systemProperty("screenshot.dir", System.getProperty("screenshot.dir", "/home/hatch/workspace/sibaq-android-cycle/screenshots/smoke"))
    // The test worker JVMs need the same egress proxy + MITM truststore as the
    // daemon, otherwise Robolectric cannot fetch its android-all jars
    // (SSLException: Unsupported or unrecognized SSL message).
    systemProperty("javax.net.ssl.trustStore", "/home/hatch/workspace/.toolchain/certs/egress-truststore.p12")
    systemProperty("javax.net.ssl.trustStorePassword", "changeit")
    systemProperty("javax.net.ssl.trustStoreType", "PKCS12")
    // Robolectric's android-all fetcher uses repo1.maven.org, whose TLS
    // handshake is terminated by this VM's egress proxy. The android-all jar
    // is already cached in ~/.m2, so run Robolectric offline and point it
    // at the cached artifact directory.
    systemProperty("robolectric.offline", "true")
    systemProperty(
        "robolectric.dependency.dir",
        "${System.getProperty("user.home")}/.m2/repository/org/robolectric/android-all-instrumented/15-robolectric-13954326-i7",
    )
    val proxy = System.getenv("https_proxy") ?: System.getenv("HTTPS_PROXY") ?: ""
    if (proxy.isNotEmpty()) {
        val p = proxy.substringAfter("://")
        val cred = p.substringBefore("@")
        val hp = p.substringAfter("@")
        systemProperty("https.proxyHost", hp.substringBefore(":"))
        systemProperty("https.proxyPort", hp.substringAfter(":"))
        systemProperty("https.proxyUser", cred.substringBefore(":"))
        systemProperty("https.proxyPassword", cred.substringAfter(":"))
        systemProperty("http.proxyHost", hp.substringBefore(":"))
        systemProperty("http.proxyPort", hp.substringAfter(":"))
        systemProperty("http.proxyUser", cred.substringBefore(":"))
        systemProperty("http.proxyPassword", cred.substringAfter(":"))
        systemProperty("http.nonProxyHosts", "localhost|127.0.0.1")
        systemProperty("jdk.http.auth.tunneling.disabledSchemes", "")
        systemProperty("jdk.http.auth.proxying.disabledSchemes", "")
    }
}
