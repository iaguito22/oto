plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    // Lo que comparten las pruebas de :core y las del escritorio.
    sourceSets["test"].kotlin.srcDir("src/testShared/kotlin")
    jvmToolchain(21)
}

// Varios procesos solo si se piden (la CI): en el PC de casa no sobra memoria.
tasks.withType<Test>().configureEach {
    maxParallelForks = providers.gradleProperty("otoForks").map(String::toInt).getOrElse(1)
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
