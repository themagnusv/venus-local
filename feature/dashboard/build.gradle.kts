plugins {
    id("venus.android.feature")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.magnusv.venuslocal.feature.dashboard"
}

dependencies {
    implementation(libs.androidx.activity.compose)
    implementation(project(":core:hubapi"))
}
