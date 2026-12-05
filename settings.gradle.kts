pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
// GitHub Actions installs JDK 17 before starting Gradle. Keep Foojay
// available for local builds that need to provision the project toolchain.
buildscript {
    if (System.getenv("GITHUB_ACTIONS") != "true") {
        repositories {
            gradlePluginPortal()
            mavenCentral()
        }
        dependencies {
            classpath("org.gradle.toolchains.foojay-resolver-convention:org.gradle.toolchains.foojay-resolver-convention.gradle.plugin:0.8.0")
        }
    }
}
if (System.getenv("GITHUB_ACTIONS") != "true") {
    apply(plugin = "org.gradle.toolchains.foojay-resolver-convention")
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // KOMORAN (Korean morphological analyzer) is distributed via JitPack.
        maven { url = uri("https://jitpack.io") }
    }
}
rootProject.name = "PlayTranslate"
include(":app")
include(":build-tools")
include(":mnn")
include(":bergamot")
