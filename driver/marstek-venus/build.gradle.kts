plugins {
    id("venus.jvm.library")
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    api(project(":core:device"))
    implementation(project(":transport:udp"))
    implementation(libs.kotlinx.serialization.json)
}
