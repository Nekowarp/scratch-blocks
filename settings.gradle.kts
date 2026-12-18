rootProject.name = "blocks"

// Sibling checkouts are composite builds: `gradlew build` here builds them from source, and
// the dependency coordinates (io.nekowarp:vm) resolve to their projects.
includeBuild("../Nekowarp-vm-java")

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        // Compose pulls a few androidx artifacts that only live on Google Maven. dl.google.com is
        // unreachable from this network, so that repo is reached through the Aliyun mirror.
        maven("https://maven.aliyun.com/repository/google")
    }
}

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}
