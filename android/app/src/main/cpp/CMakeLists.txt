cmake_minimum_required(VERSION 3.22.1)
project(callscribe LANGUAGES C CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
add_compile_options(-O3)
# ARMv8-A includes NEON. Avoid targeting extensions of the build host or newer phones.
if(ANDROID_ABI STREQUAL "arm64-v8a")
    add_compile_options(-march=armv8-a)
endif()
foreach(option BUILD_SHARED_LIBS WHISPER_BUILD_TESTS WHISPER_BUILD_EXAMPLES WHISPER_BUILD_SERVER
        GGML_NATIVE GGML_OPENMP GGML_VULKAN GGML_METAL GGML_CUDA GGML_BLAS GGML_CPU_ALL_VARIANTS
        GGML_AVX GGML_AVX2 GGML_FMA GGML_F16C GGML_LLAMAFILE)
    set(${option} OFF CACHE BOOL "" FORCE)
endforeach()
add_subdirectory(whisper.cpp EXCLUDE_FROM_ALL)
add_library(callscribe_whisper SHARED whisper_jni.cpp)
target_link_libraries(callscribe_whisper PRIVATE whisper log)
