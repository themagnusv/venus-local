// HTTP API for the app, the web UI and other systems.
plugins {
    id("venus.jvm.library")
}

dependencies {
    api(project(":server:hub"))
    api(project(":core:hubapi"))
    api(libs.ktor.server.cio) // HubApi.start() returns its server
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.server.status.pages)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.ktor.server.sse)

    testImplementation(testFixtures(project(":server:hub")))
    testImplementation(libs.ktor.server.test.host)
}
