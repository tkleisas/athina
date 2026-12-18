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
    mainClass.set("com.tkleisas.athina.tools.IvrDemoKt")
}

dependencies {
    implementation(project(":libs:speech-core"))
    implementation(project(":libs:speech-stt"))
    implementation(project(":libs:speech-tts"))
    implementation(project(":libs:llm"))
    implementation(project(":libs:llm-llamacpp"))
    implementation(project(":libs:speech-agent"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
}

tasks.matching { it.name == "run" }.configureEach {
    dependsOn(":libs:speech-stt:copyDesktopNative", ":libs:llm-llamacpp:copyDesktopNative")
}
