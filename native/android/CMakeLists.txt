# SPDX-License-Identifier: MIT
# Copyright (c) 2026 johnmeissner (rf-atak-plugin)
#
# librfdlcodec2.so: the JNI side of the ATAK plugin's Codec2 class, with Codec2 linked in statically.
# CODEC2_ROOT holds one prebuilt Codec2 per ABI (scripts/build-codec2.sh android):
#   ${CODEC2_ROOT}/${ANDROID_ABI}/lib/libcodec2.a and .../include/codec2/*.h
cmake_minimum_required(VERSION 3.18)
project(rfdlcodec2 C)

if(NOT CODEC2_ROOT)
  message(FATAL_ERROR "Set CODEC2_ROOT (gradle -Pcodec2.android=DIR; build it with scripts/build-codec2.sh android DIR)")
endif()
set(C2 ${CODEC2_ROOT}/${ANDROID_ABI})
if(NOT EXISTS ${C2}/lib/libcodec2.a)
  message(FATAL_ERROR "No Codec2 for ${ANDROID_ABI} in ${C2}")
endif()

add_library(codec2_static STATIC IMPORTED)
set_target_properties(codec2_static PROPERTIES IMPORTED_LOCATION ${C2}/lib/libcodec2.a)

add_library(rfdlcodec2 SHARED ${CMAKE_CURRENT_LIST_DIR}/../jni/rfdl_codec2_jni.c)
target_include_directories(rfdlcodec2 PRIVATE ${C2}/include)
target_link_libraries(rfdlcodec2 codec2_static m log)
# 16 KB pages (Android 15+)
target_link_options(rfdlcodec2 PRIVATE "-Wl,-z,max-page-size=16384")
