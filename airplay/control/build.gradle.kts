plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":core:crypto"))
    implementation(project(":core:plist"))
    implementation(project(":airplay:pairing"))
    implementation(project(":airplay:audio"))
    implementation(project(":airplay:mirror"))
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.junit)
    testImplementation(testFixtures(project(":airplay:pairing")))
    testImplementation(libs.kotlinx.coroutines.core)
}
