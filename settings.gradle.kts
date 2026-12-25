pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
gradle.beforeProject { extensions.extraProperties.set("android.useAndroidX", "true") }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "TuiVoz"
include(":app")
