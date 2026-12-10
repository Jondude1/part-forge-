// The photo-scan core shared by PartForge and PartForge Camera: plain Kotlin with no Android
// classes, so every step can be tested on the build machine with made-up photos.
plugins {
    id("org.jetbrains.kotlin.jvm")
}

kotlin { jvmToolchain(17) }

dependencies {
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    maxHeapSize = "3g"
    systemProperty("java.awt.headless", "true")
    testLogging { events("passed", "failed"); showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
