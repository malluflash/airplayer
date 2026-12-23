pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "airplay-app"

include(":app")
include(":core:plist")
include(":core:crypto")
include(":airplay:discovery")
include(":airplay:pairing")
include(":airplay:control")
include(":airplay:mirror")
include(":airplay:fairplay")
include(":airplay:audio")
include(":media-pipeline")
include(":tv-ui")

project(":core:plist").projectDir = file("core/plist")
project(":core:crypto").projectDir = file("core/crypto")
project(":airplay:discovery").projectDir = file("airplay/discovery")
project(":airplay:pairing").projectDir = file("airplay/pairing")
project(":airplay:control").projectDir = file("airplay/control")
project(":airplay:mirror").projectDir = file("airplay/mirror")
project(":airplay:audio").projectDir = file("airplay/audio")
project(":airplay:fairplay").projectDir = file("airplay/fairplay")
