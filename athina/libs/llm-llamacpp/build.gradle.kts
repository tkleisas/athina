import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.library")
}

val moduleDir = project.projectDir
val desktopNative = moduleDir.resolve("build/native-desktop/libllama_jni.so")
val androidNative = moduleDir.resolve("build/generated/jniLibs/arm64-v8a/libllama_jni.so")
val desktopResourcesDir = layout.buildDirectory.dir("generated/native-resources/main")

val buildNativeDesktop = tasks.register<Exec>("buildNativeDesktop") {
    group = "native"
    description = "Builds llama.cpp + libllama_jni.so for Linux x86_64"
    workingDir = moduleDir
    commandLine("bash", "scripts/build-native.sh", "desktop")
    inputs.file(moduleDir.resolve("native/llama_jni.cpp"))
    inputs.file(moduleDir.resolve("native/CMakeLists.txt"))
    inputs.file(moduleDir.resolve("scripts/build-native.sh"))
    outputs.file(desktopNative)
    onlyIf { !desktopNative.exists() }
}

val buildNativeAndroid = tasks.register<Exec>("buildNativeAndroid") {
    group = "native"
    description = "Builds llama.cpp + libllama_jni.so for Android (arm64-v8a)"
    workingDir = moduleDir
    environment("ANDROID_SDK_ROOT", System.getenv("ANDROID_SDK_ROOT") ?: System.getProperty("user.home") + "/Android/Sdk")
    commandLine("bash", "scripts/build-native.sh", "android", "arm64-v8a")
    inputs.file(moduleDir.resolve("native/llama_jni.cpp"))
    inputs.file(moduleDir.resolve("native/CMakeLists.txt"))
    inputs.file(moduleDir.resolve("scripts/build-native.sh"))
    outputs.file(androidNative)
    onlyIf { !androidNative.exists() }
}

val copyDesktopNative = tasks.register<Copy>("copyDesktopNative") {
    group = "native"
    dependsOn(buildNativeDesktop)
    from(desktopNative)
    into(desktopResourcesDir.map { it.dir("native/linux-x64") })
}

kotlin {
    androidTarget {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    sourceSets {
        val jvmCommonMain by creating { dependsOn(commonMain.get()) }
        commonMain.dependencies {
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
        }
        val desktopMain by getting {
            dependsOn(jvmCommonMain)
            resources.srcDir(desktopResourcesDir)
            dependencies {
                api(project(":libs:llm"))
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
            }
        }
        getByName("androidMain").apply {
            dependsOn(jvmCommonMain)
            dependencies {
                api(project(":libs:llm"))
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
            }
        }
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}

android {
    namespace = "com.tkleisas.athina.llm.llamacpp"
    compileSdk = 36
    defaultConfig { minSdk = 29 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

tasks.matching { it.name == "desktopProcessResources" }.configureEach {
    dependsOn(copyDesktopNative)
}

tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn(buildNativeAndroid)
}
