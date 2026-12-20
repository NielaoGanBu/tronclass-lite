pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "tronclass-lite"
include(":app", ":schedule")
// Only explicit opt-in builds include the Alipay SDK and trusted wallet adapter.
if (providers.gradleProperty("walletSdk").orNull == "true") include(":wallet-sdk")
