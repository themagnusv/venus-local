plugins {
    id("venus.android.library")
}

android {
    namespace = "dev.magnusv.venuslocal.transport.ble"
}

dependencies {
    implementation(project(":core:device"))
    implementation(libs.androidx.core.ktx)
}
