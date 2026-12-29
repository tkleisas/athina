pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Athina"
include(":assistant-shared")
include(":androidApp")
include(":desktopApp")
include(":libs:speech-core")
include(":libs:speech-stt")
include(":libs:speech-tts")
include(":libs:llm")
include(":libs:llm-llamacpp")
include(":libs:speech-agent")
include(":tools:speech-cli")
include(":tools:ivr-demo")
include(":tools:model-bench")
