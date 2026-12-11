// Sends alerts to ntfy, Telegram, Pushover and Home Assistant webhooks.
plugins {
    id("venus.jvm.library")
}

dependencies {
    implementation(project(":server:integration-api"))
    implementation(libs.kotlinx.serialization.json)
}
