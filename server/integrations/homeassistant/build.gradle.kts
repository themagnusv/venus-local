// Home Assistant through MQTT discovery: the batteries appear with their readings and controls.
plugins {
    id("venus.jvm.library")
}

dependencies {
    implementation(project(":server:integration-api"))
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.paho.mqtt)

    testImplementation(libs.testcontainers)
}
