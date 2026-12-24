plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.android.lint)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(libs.kotlinx.coroutines.core)
    // Los temas: YAML 1.2 como el del escritorio, con la línea de cada valor. La 3 pide Java 11, que Android 10 no tiene entero.
    implementation(libs.snakeyaml.engine)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(kotlin("test"))
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
    // Las pruebas al azar, con millones de casos: -Pazar=largo.
    systemProperty("azar", providers.gradleProperty("azar").getOrElse(""))
}
