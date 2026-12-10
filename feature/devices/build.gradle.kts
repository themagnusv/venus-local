plugins {
    id("venus.android.feature")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.magnusv.venuslocal.feature.devices"
}

dependencies {
    implementation(project(":transport:ble"))
    implementation(libs.androidx.activity.compose)
}
