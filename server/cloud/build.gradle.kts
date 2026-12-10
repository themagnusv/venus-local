// Battery-facing: answers the vendor cloud's calls and talks to the batteries on the local broker.
plugins {
    id("venus.jvm.library")
}

dependencies {
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.paho.mqtt)
}
