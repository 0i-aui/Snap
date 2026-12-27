cmake_minimum_required(VERSION 3.22.1)
project(pulsemedia_ffmpeg C)

set(PULSEMEDIA_FFMPEG_ROOT "" CACHE PATH "Path to cross-compiled FFmpeg build root (containing <abi>/include and <abi>/lib)")
set(PULSEMEDIA_ENABLE_MP3LAME "0" CACHE STRING "1 when FFmpeg was compiled with --enable-gpl --enable-libmp3lame")

add_library(pulsemedia_ffmpeg SHARED pulsemedia_ffmpeg.c)

target_compile_options(pulsemedia_ffmpeg PRIVATE -Wall -Wextra -Wno-unused-parameter)

# Enforce 16 KB ELF page alignment for Android 15+ devices.
target_link_options(pulsemedia_ffmpeg PRIVATE
    "-Wl,-z,max-page-size=16384"
    "-Wl,-z,common-page-size=16384"
)

find_library(log-lib log)

set(FFMPEG_ABI_DIR "${PULSEMEDIA_FFMPEG_ROOT}/${ANDROID_ABI}")
if(EXISTS "${FFMPEG_ABI_DIR}/include/libavformat/avformat.h" AND EXISTS "${FFMPEG_ABI_DIR}/lib/libavformat.so")
    message(STATUS "PulseMedia FFmpeg: linking prebuilt shared libraries from ${FFMPEG_ABI_DIR}")

    foreach(fflib avutil swresample avcodec avformat)
        add_library(${fflib} SHARED IMPORTED)
        set_target_properties(${fflib} PROPERTIES
            IMPORTED_LOCATION "${FFMPEG_ABI_DIR}/lib/lib${fflib}.so"
        )
    endforeach()

    target_include_directories(pulsemedia_ffmpeg PRIVATE "${FFMPEG_ABI_DIR}/include")
    target_compile_definitions(pulsemedia_ffmpeg PRIVATE PULSEMEDIA_HAS_FFMPEG=1)

    if(PULSEMEDIA_ENABLE_MP3LAME STREQUAL "1")
        target_compile_definitions(pulsemedia_ffmpeg PRIVATE PULSEMEDIA_HAS_MP3LAME=1)
    endif()

    target_link_libraries(pulsemedia_ffmpeg
        avformat
        avcodec
        swresample
        avutil
        ${log-lib}
    )
else()
    message(WARNING "PulseMedia FFmpeg prebuilts not found at ${FFMPEG_ABI_DIR}; building JNI bridge without libav* (run scripts/build-ffmpeg-android.sh first).")
    target_compile_definitions(pulsemedia_ffmpeg PRIVATE PULSEMEDIA_HAS_FFMPEG=0)
    target_link_libraries(pulsemedia_ffmpeg ${log-lib})
endif()
