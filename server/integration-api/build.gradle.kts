// The contract between the hub and the systems it connects to: all an integration may use.
plugins {
    id("venus.jvm.library")
}

dependencies {
    api(project(":core:device"))
}
