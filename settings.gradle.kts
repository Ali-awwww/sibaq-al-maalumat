pluginManagement {
    repositories {
        google()
        mavenCentral()
    }
    // The Gradle Plugin Portal (plugins.gradle.org) is unreachable through
    // this VM's egress proxy (Java reads time out), so map every plugin id
    // to its marker module and resolve it from Google / Maven Central.
    resolutionStrategy {
        eachPlugin {
            if (requested.id.id == "com.android.application") {
                useModule("com.android.application:com.android.application.gradle.plugin:8.13.2")
            }
            if (requested.id.id == "org.jetbrains.kotlin.android") {
                useModule("org.jetbrains.kotlin.android:org.jetbrains.kotlin.android.gradle.plugin:2.5.0")
            }
            if (requested.id.id == "org.jetbrains.kotlin.plugin.compose") {
                useModule("org.jetbrains.kotlin.plugin.compose:org.jetbrains.kotlin.plugin.compose.gradle.plugin:2.5.0")
            }
            if (requested.id.id == "org.jetbrains.kotlin.kapt") {
                useModule("org.jetbrains.kotlin.kapt:org.jetbrains.kotlin.kapt.gradle.plugin:2.5.0")
            }
        }
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "sibaq-al-maalumat"
include(":app")
