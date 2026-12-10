plugins {
    id("venus.android.library")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.magnusv.venuslocal.core.data"
}

dependencies {
    api(project(":core:device"))
    api(project(":core:hubapi"))
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.serialization.json)
}
