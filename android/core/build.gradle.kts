// Phylla's platform-neutral core: the book converters (EPUB, FB2, MOBI/AZW3,
// TXT) and the reader's pure logic. Plain JVM Kotlin, so its tests run
// without a device.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api(libs.kotlinx.serialization.json)
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
    // Tests read the shared assets (hyphenation patterns) from the monorepo.
    systemProperty("phylla.sharedAssets", rootProject.file("../shared/assets").absolutePath)
    maxHeapSize = "2g"
}
