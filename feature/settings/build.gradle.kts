plugins {
    id("venus.android.feature")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.magnusv.venuslocal.feature.settings"
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(project(":core:hubapi"))
}
