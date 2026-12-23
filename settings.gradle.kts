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
rootProject.name = "ClipForge"
include(":app")
include(":core:ui", ":core:data")
include(":feature:library", ":feature:recorder", ":feature:editor", ":feature:creator")
