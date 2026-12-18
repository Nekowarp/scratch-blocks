plugins {
    kotlin("jvm") version "2.3.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.21"
    id("org.jetbrains.compose") version "1.13.0"
}

group = "io.nekowarp"
version = "0.1.0-SNAPSHOT"

dependencies {
    // Json only (the block tree is project.json's own shape); no part of the VM is linked in.
    implementation("io.nekowarp:vm:0.1.0-SNAPSHOT")
    implementation(compose.desktop.currentOs)
    implementation("org.jetbrains.compose.foundation:foundation:1.13.0")
}

kotlin {
    jvmToolchain(25)
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}
