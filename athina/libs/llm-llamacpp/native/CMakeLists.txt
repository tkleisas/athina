cmake_minimum_required(VERSION 3.22.1)
project(llama_jni CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

if(NOT LLAMA_BUILD_DIR)
    message(FATAL_ERROR "LLAMA_BUILD_DIR must point to the llama.cpp build directory")
endif()
if(NOT LLAMA_SRC_DIR)
    set(LLAMA_SRC_DIR "${CMAKE_CURRENT_LIST_DIR}/../../../third_party/llama.cpp")
endif()

add_library(llama_jni SHARED llama_jni.cpp)
target_include_directories(llama_jni PRIVATE
    "${LLAMA_SRC_DIR}/include"
    "${LLAMA_SRC_DIR}/common"
    "${LLAMA_SRC_DIR}/ggml/include"
    "${LLAMA_SRC_DIR}/vendor"
    "${LLAMA_SRC_DIR}/src"
)

set(_archives
    "${LLAMA_BUILD_DIR}/common/libllama-common.a"
    "${LLAMA_BUILD_DIR}/common/libllama-common-base.a"
    "${LLAMA_BUILD_DIR}/src/libllama.a"
    "${LLAMA_BUILD_DIR}/ggml/src/libggml.a"
    "${LLAMA_BUILD_DIR}/ggml/src/libggml-cpu.a"
    "${LLAMA_BUILD_DIR}/ggml/src/libggml-base.a"
)
if(EXISTS "${LLAMA_BUILD_DIR}/vendor/cpp-httplib/libcpp-httplib.a")
    list(APPEND _archives "${LLAMA_BUILD_DIR}/vendor/cpp-httplib/libcpp-httplib.a")
endif()
foreach(_archive IN LISTS _archives)
    if(NOT EXISTS "${_archive}")
        message(FATAL_ERROR "Missing static archive: ${_archive} (build llama.cpp first)")
    endif()
endforeach()

if(ANDROID)
    target_compile_options(llama_jni PRIVATE -O3 -fvisibility=hidden -ffunction-sections -fdata-sections)
    target_link_libraries(llama_jni PRIVATE
        "-Wl,--start-group" ${_archives} "-Wl,--end-group"
        "-Wl,--exclude-libs,ALL" "-Wl,--gc-sections"
        dl m log
    )
else()
    if(NOT JAVA_INCLUDE_PATH)
        message(FATAL_ERROR "JAVA_INCLUDE_PATH must point to <jdk>/include")
    endif()
    target_include_directories(llama_jni PRIVATE "${JAVA_INCLUDE_PATH}")
    if(JAVA_INCLUDE_PATH2)
        target_include_directories(llama_jni PRIVATE "${JAVA_INCLUDE_PATH2}")
    endif()
    target_compile_options(llama_jni PRIVATE -O3 -fvisibility=hidden)
    target_link_libraries(llama_jni PRIVATE
        "-Wl,--start-group" ${_archives} "-Wl,--end-group"
        "-Wl,--gc-sections"
        dl m pthread
    )
endif()
