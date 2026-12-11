pluginManagement {
    includeBuild("build-logic")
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

rootProject.name = "VenusLocal"

// Shared, pure Kotlin: used by the app and the server.
include(":core:model")
include(":core:device")
include(":transport:udp")
include(":core:hubapi")
include(":driver:marstek-venus")
include(":server:cloud")
include(":server:hub")
include(":server:api")
include(":server:integration-api")
include(":server:integrations:notify")
include(":server:integrations:homeassistant")
include(":server:app")

// Android app. Skipped for server-only builds (Docker) so no Android SDK is needed there.
if (System.getenv("VENUS_SERVER_ONLY") == null) {
    include(":app")
    include(":core:designsystem")
    include(":core:data")
    include(":core:ui")
    include(":transport:ble")
    include(":feature:devices")
    include(":feature:dashboard")
    include(":feature:settings")
    include(":feature:mode")
    include(":feature:stats")
}
