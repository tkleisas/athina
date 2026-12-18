import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

version = "0.1.0"

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

val workspaceRoot = rootProject.projectDir.parentFile

dependencies {
    implementation(project(":assistant-shared"))
    implementation(compose.desktop.currentOs)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
}

compose.desktop {
    application {
        mainClass = "com.tkleisas.athina.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Deb, TargetFormat.AppImage)
            packageName = "Athina"
            packageVersion = "0.1.0"
            description = "Athina — local English & Greek voice assistant (Cohere STT, Supertonic TTS, llama.cpp)"
            vendor = "Tasos Kleisas"
            modules("java.desktop")
            linux {
                packageName = "athina"
            }
        }
    }
}

tasks.matching { it.name == "run" && it is JavaExec }.configureEach {
    dependsOn(":libs:speech-stt:copyDesktopNative", ":libs:llm-llamacpp:copyDesktopNative")
    val exec = this as JavaExec
    exec.workingDir = workspaceRoot
    exec.systemProperty("athina.repo.root", workspaceRoot.absolutePath)
    exec.systemProperty("localspeech.repo.root", workspaceRoot.absolutePath)
    exec.systemProperty("athina.stt.model", workspaceRoot.resolve("models/cohere-nano/cohere-nano-Q8_0.gguf").absolutePath)
    exec.systemProperty("localspeech.model", workspaceRoot.resolve("models/cohere-nano/cohere-nano-Q8_0.gguf").absolutePath)
    exec.systemProperty("athina.tts.dir", workspaceRoot.resolve("models/tts/supertonic-3").absolutePath)
    exec.systemProperty("athina.llm.model", workspaceRoot.resolve("models/llm/Qwen3.5-2B-Q4_K_M.gguf").absolutePath)
    exec.jvmArgs("-Xmx3g")
}
