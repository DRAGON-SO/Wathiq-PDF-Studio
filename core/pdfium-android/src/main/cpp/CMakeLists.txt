cmake_minimum_required(VERSION 3.22.1)
project(wathiq_pdfium)

add_library(pdfium SHARED IMPORTED)
set_target_properties(pdfium PROPERTIES
    IMPORTED_LOCATION "${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}/libpdfium.so")

add_library(wathiq_pdfium SHARED wathiq_pdfium_jni.cpp)

target_include_directories(wathiq_pdfium PRIVATE include)
target_link_libraries(wathiq_pdfium pdfium log)

# 16KB page-size alignment for 64-bit ABIs (required by Google Play for
# targetSdk 35 apps and verified with readelf on the built library).
if(ANDROID_ABI STREQUAL "arm64-v8a" OR ANDROID_ABI STREQUAL "x86_64")
    target_link_options(wathiq_pdfium PRIVATE "-Wl,-z,max-page-size=16384")
endif()
