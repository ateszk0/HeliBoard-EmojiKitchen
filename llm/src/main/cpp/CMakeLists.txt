# SPDX-License-Identifier: GPL-3.0-only
cmake_minimum_required(VERSION 3.22)
project(llm_jni C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

include(FetchContent)

set(BUILD_SHARED_LIBS ON)
set(GGML_NATIVE OFF)
set(GGML_OPENMP OFF)
set(GGML_LLAMAFILE OFF)
set(GGML_CCACHE OFF)
set(LLAMA_BUILD_COMMON OFF)
set(LLAMA_BUILD_TESTS OFF)
set(LLAMA_BUILD_TOOLS OFF)
set(LLAMA_BUILD_EXAMPLES OFF)
set(LLAMA_BUILD_SERVER OFF)
set(LLAMA_BUILD_APP OFF)
set(LLAMA_OPENSSL OFF)

if(ANDROID)
    # one build of the compute code per processor generation, the best one is picked on the phone
    set(GGML_BACKEND_DL ON)
    set(GGML_CPU_ALL_VARIANTS ON)
endif()

# a local copy of llama.cpp can be used instead of downloading it
if(DEFINED ENV{LLAMA_CPP_DIR})
    set(FETCHCONTENT_SOURCE_DIR_LLAMA "$ENV{LLAMA_CPP_DIR}")
endif()
FetchContent_Declare(llama
    URL https://github.com/ggml-org/llama.cpp/archive/refs/tags/b13844.tar.gz
    URL_HASH SHA256=cc03b91407159ab9c65d3154d3be61e2751c1f5383067ca134fa53dda995a991)
FetchContent_MakeAvailable(llama)

add_library(llm_jni SHARED llm_jni.cpp)
target_link_libraries(llm_jni PRIVATE llama ggml)

if(ANDROID)
    target_link_libraries(llm_jni PRIVATE log)
else()
    # only for trying the native code on a computer
    find_package(JNI REQUIRED)
    target_include_directories(llm_jni PRIVATE ${JNI_INCLUDE_DIRS})
endif()
