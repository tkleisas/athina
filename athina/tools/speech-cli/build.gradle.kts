import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
    application
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

application {
    mainClass.set("com.tkleisas.athina.tools.SpeechCliKt")
}

dependencies {
    implementation(project(":libs:speech-core"))
    implementation(project(":libs:speech-stt"))
    implementation(project(":libs:speech-tts"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
}

tasks.matching { it.name == "run" }.configureEach {
    dependsOn(":libs:speech-stt:copyDesktopNative")
}
