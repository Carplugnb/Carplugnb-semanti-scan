// Maven Central 이 CI 를 잠깐씩 막을 때(429)가 있어서 Google 이 운영하는 공식 복제 저장소를 먼저 봐요
val centralMirror = "https://maven-central.storage-download.googleapis.com/maven2/"

pluginManagement {
    repositories { google(); maven("https://maven-central.storage-download.googleapis.com/maven2/"); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven(centralMirror)
        mavenCentral()
        maven("https://jitpack.io")   // usb-serial-for-android (유선 USB ELM327)
    }
}
rootProject.name = "semanti-scan"
include(":core", ":app")
