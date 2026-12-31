// Records the batteries, keeps history and statistics, raises alerts.
plugins {
    id("venus.jvm.library")
    alias(libs.plugins.kotlin.serialization)
    `java-test-fixtures`
}

dependencies {
    api(project(":driver:marstek-venus"))
    api(project(":server:cloud"))
    api(project(":server:integration-api"))
    implementation(libs.postgresql)
    implementation(libs.sqlite.jdbc)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.hikari)
    implementation(libs.flyway.core)
    implementation(libs.flyway.postgresql)

    testFixturesApi(project(":core:device"))
    testFixturesImplementation(libs.junit)
    testFixturesImplementation(libs.testcontainers.postgresql)
}
