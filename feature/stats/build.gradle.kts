plugins {
    id("venus.android.feature")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.magnusv.venuslocal.feature.stats"
}

dependencies {
    implementation(project(":core:hubapi"))
}
