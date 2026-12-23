plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api(libs.bouncycastle.prov)
    testImplementation(libs.junit)
}
