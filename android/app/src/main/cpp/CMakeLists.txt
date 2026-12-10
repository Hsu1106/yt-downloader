cmake_minimum_required(VERSION 3.18)
project(mp3enc C)

# LAME 3.99.5（LGPL，原始碼在 lame/）：只用來把下載的聲音轉成 MP3
file(GLOB LAME_SOURCES ${CMAKE_CURRENT_SOURCE_DIR}/lame/*.c)
add_library(mp3enc SHARED mp3enc.c ${LAME_SOURCES})
target_include_directories(mp3enc PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/lame)
target_compile_definitions(mp3enc PRIVATE HAVE_CONFIG_H STDC_HEADERS)
target_compile_options(mp3enc PRIVATE -O2 -w -fno-strict-aliasing)
target_link_libraries(mp3enc m)
