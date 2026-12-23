plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-test-fixtures`
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(libs.bouncycastle.prov)
    implementation(project(":core:crypto"))
    implementation(project(":core:plist"))
    testImplementation(libs.junit)
    testFixturesImplementation(libs.bouncycastle.prov)
    testFixturesImplementation(project(":core:plist"))
}
