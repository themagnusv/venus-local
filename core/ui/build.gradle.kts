plugins {
    id("venus.android.compose")
}

android {
    namespace = "dev.magnusv.venuslocal.core.ui"
}

dependencies {
    api(project(":core:device"))
    api(project(":core:designsystem"))
    implementation(project(":transport:ble"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
}
