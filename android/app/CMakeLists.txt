
cmake_minimum_required(VERSION 3.2)

set(CMAKE_CXX_STANDARD 14)

add_library(chiaki-jni SHARED
        src/main/cpp/chiaki-jni.c
        src/main/cpp/log.h
        src/main/cpp/log.c
        src/main/cpp/video-decoder.h
        src/main/cpp/video-decoder.c
        src/main/cpp/audio-decoder.h
        src/main/cpp/audio-decoder.c
        src/main/cpp/audio-output.h
        src/main/cpp/audio-output.cpp
        src/main/cpp/circular-fifo.hpp)
target_link_libraries(chiaki-jni chiaki-lib)

find_library(ANDROID_LIB_LOG log)
find_library(ANDROID_LIB_MEDIANDK mediandk)
find_library(ANDROID_LIB_ANDROID android)
target_link_libraries(chiaki-jni "${ANDROID_LIB_LOG}" "${ANDROID_LIB_MEDIANDK}" "${ANDROID_LIB_ANDROID}")

find_package (oboe REQUIRED CONFIG)
target_link_libraries(chiaki-jni oboe::oboe)

# USB HDMI capture cards (UVC): libusb + libuvc, built from source
include(FetchContent)
FetchContent_Declare(libusb
        GIT_REPOSITORY https://github.com/libusb/libusb.git
        GIT_TAG v1.0.27)
FetchContent_Declare(libuvc
        GIT_REPOSITORY https://github.com/libuvc/libuvc.git
        GIT_TAG 7955bb1b28c95209d980d481ab02fd66a2234195)
FetchContent_GetProperties(libusb)
if(NOT libusb_POPULATED)
        FetchContent_Populate(libusb)
endif()
FetchContent_GetProperties(libuvc)
if(NOT libuvc_POPULATED)
        FetchContent_Populate(libuvc)
endif()

add_library(usb-static STATIC
        ${libusb_SOURCE_DIR}/libusb/core.c
        ${libusb_SOURCE_DIR}/libusb/descriptor.c
        ${libusb_SOURCE_DIR}/libusb/hotplug.c
        ${libusb_SOURCE_DIR}/libusb/io.c
        ${libusb_SOURCE_DIR}/libusb/sync.c
        ${libusb_SOURCE_DIR}/libusb/strerror.c
        ${libusb_SOURCE_DIR}/libusb/os/linux_usbfs.c
        ${libusb_SOURCE_DIR}/libusb/os/events_posix.c
        ${libusb_SOURCE_DIR}/libusb/os/threads_posix.c
        ${libusb_SOURCE_DIR}/libusb/os/linux_netlink.c)
target_include_directories(usb-static PRIVATE ${libusb_SOURCE_DIR}/android ${libusb_SOURCE_DIR}/libusb/os)
target_include_directories(usb-static PUBLIC ${libusb_SOURCE_DIR}/libusb)
target_compile_options(usb-static PRIVATE -fvisibility=hidden -pthread -w)

set(LIBUVC_GENERATED_INCLUDE ${CMAKE_CURRENT_BINARY_DIR}/libuvc-generated)
file(WRITE ${LIBUVC_GENERATED_INCLUDE}/libuvc/libuvc_config.h
        "#ifndef LIBUVC_CONFIG_H\n#define LIBUVC_CONFIG_H\n#define LIBUVC_VERSION_MAJOR 0\n#define LIBUVC_VERSION_MINOR 0\n#define LIBUVC_VERSION_PATCH 7\n#define LIBUVC_VERSION_STR \"0.0.7\"\n#define LIBUVC_VERSION_INT 7\n#define LIBUVC_VERSION_GTE(a,b,c) 1\n#endif\n")
add_library(uvc-static STATIC
        ${libuvc_SOURCE_DIR}/src/ctrl.c
        ${libuvc_SOURCE_DIR}/src/ctrl-gen.c
        ${libuvc_SOURCE_DIR}/src/device.c
        ${libuvc_SOURCE_DIR}/src/diag.c
        ${libuvc_SOURCE_DIR}/src/frame.c
        ${libuvc_SOURCE_DIR}/src/init.c
        ${libuvc_SOURCE_DIR}/src/stream.c
        ${libuvc_SOURCE_DIR}/src/misc.c)
target_include_directories(uvc-static PUBLIC ${libuvc_SOURCE_DIR}/include ${LIBUVC_GENERATED_INCLUDE})
target_compile_options(uvc-static PRIVATE -w)
target_link_libraries(uvc-static usb-static)

add_library(uvc-capture SHARED src/main/cpp/uvc-capture.c)
target_link_libraries(uvc-capture uvc-static usb-static "${ANDROID_LIB_LOG}")
