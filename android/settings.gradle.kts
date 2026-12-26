pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io") { content { includeModule("com.github.Yalantis", "ucrop") } }
    }
}
rootProject.name = "PiliPlus"
include(":app", ":core:network", ":core:data", ":core:designsystem",
    ":feature:account", ":feature:settings", ":feature:browse",
    ":feature:player", ":feature:download", ":feature:tools")
