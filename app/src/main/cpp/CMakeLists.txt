cmake_minimum_required(VERSION 3.22.1)
project(note8vr LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if(NOT CARDBOARD_SDK_DIR OR NOT EXISTS "${CARDBOARD_SDK_DIR}/include/cardboard.h")
  message(FATAL_ERROR "Cardboard SDK not found (CARDBOARD_SDK_DIR=${CARDBOARD_SDK_DIR}). Run scripts/fetch_deps.sh")
endif()

# Google Cardboard SDK native library (libGfxPluginCardboard.so), built from
# the pinned upstream sources with their own CMake project.
add_subdirectory(${CARDBOARD_SDK_DIR} ${CMAKE_CURRENT_BINARY_DIR}/cardboard_sdk)

add_library(note8vr SHARED
    gl_util.cc
    jni_bridge.cc
    meshes.cc
    scene_renderer.cc
    vr_app.cc
    yuv.cc)

target_include_directories(note8vr PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}
    ${CARDBOARD_SDK_DIR}/include)

target_compile_options(note8vr PRIVATE -Wall -Wextra -Wno-unused-parameter -O2)

target_link_libraries(note8vr
    GfxPluginCardboard
    android
    log
    EGL
    GLESv3)
