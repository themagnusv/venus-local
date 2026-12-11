plugins {
    id("venus.android.compose")
}

android {
    namespace = "dev.magnusv.venuslocal.core.designsystem"
}

dependencies {
    api(project(":core:model"))
}
