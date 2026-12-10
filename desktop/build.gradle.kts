plugins {
    id("org.jetbrains.kotlin.jvm")
    application
}

kotlin { jvmToolchain(17) }
dependencies {
    implementation(project(":core"))
    implementation("net.java.dev.jna:jna:5.17.0")
    implementation("org.jetbrains.runtime:jbr-api:1.10.2")
    testImplementation("junit:junit:4.13.2")
}
application {
    mainClass.set("spicy.desktop.MainKt")
    applicationName = "SpicyLyrics"
    applicationDefaultJvmArgs = listOf("--enable-native-access=ALL-UNNAMED")
}

tasks.jar {
    val libraries = configurations.runtimeClasspath
    inputs.files(libraries)
    doFirst {
        manifest.attributes("Class-Path" to libraries.get().files.joinToString(" ") { it.name })
    }
}
