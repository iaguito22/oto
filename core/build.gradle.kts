import java.lang.management.ManagementFactory

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    // Lo que comparten las pruebas de :core y las del escritorio.
    sourceSets["test"].kotlin.srcDir("src/testShared/kotlin")
    jvmToolchain(21)
}

dependencies {
    api(project(":innertube"))
    api(libs.coroutines.core)
    api(libs.datastore.core)
    api(libs.org.json)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    // Solo para compilar `dj/ort`: la biblioteca nativa la pone cada aplicación.
    compileOnly(libs.onnxruntime.jvm)
    testImplementation(libs.junit)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.ktor.client.content.negotiation)
    testImplementation(libs.ktor.serialization.json)
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
}

tasks.withType<Test>().configureEach {
    // Un fork en CI (CPU compartida); en local, acotado por CPU y RAM para no disparar la memoria.
    maxParallelForks = if (System.getenv("CI") != null) {
        1
    } else {
        val byCpu = Runtime.getRuntime().availableProcessors() / 2
        val osBean = ManagementFactory.getOperatingSystemMXBean() as? com.sun.management.OperatingSystemMXBean
        val byRam = osBean?.let { ((it.totalMemorySize / (1024L * 1024L * 1024L)) - 4L) / 2L }?.toInt() ?: 2
        minOf(byCpu, byRam).coerceIn(1, 3)
    }
}
