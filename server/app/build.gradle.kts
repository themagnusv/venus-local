// The server process: reads the configuration and starts the enabled parts.
plugins {
    id("venus.jvm.library")
    application
}

application {
    applicationName = "venus-local-server"
    mainClass.set("dev.magnusv.venuslocal.server.MainKt")
}

dependencies {
    implementation(project(":server:cloud"))
    implementation(project(":server:hub"))
    implementation(project(":server:api"))
    // Built-in integrations; found through ServiceLoader like plugins.
    runtimeOnly(project(":server:integrations:notify"))
    runtimeOnly(project(":server:integrations:homeassistant"))
    implementation(project(":transport:udp"))
    runtimeOnly(libs.slf4j.simple)
}
