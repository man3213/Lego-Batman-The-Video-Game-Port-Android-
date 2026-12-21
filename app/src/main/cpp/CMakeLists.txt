cmake_minimum_required(VERSION 3.22.1)
project(retrobridge LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(retrobridge SHARED
    libretro_bridge.cpp
)

target_link_libraries(retrobridge
    android
    log
    EGL
    GLESv3
    dl
)
