# SPDX-License-Identifier: MIT
# Copyright (c) 2026 johnmeissner (rf-atak-plugin)
#
# rfdlcodec2 for the TAKX plugin (Windows with MinGW, Linux): the JNI side of me.radiomesh.rfdl.codec.Codec2
# with Codec2 linked in statically, so it is one self-contained library.
# CODEC2_ROOT: a static Codec2 (scripts/build-codec2.sh desktop): lib/libcodec2.a, include/codec2/*.h
cmake_minimum_required(VERSION 3.18)
project(rfdlcodec2 C)

find_package(JNI REQUIRED)
if(NOT EXISTS ${CODEC2_ROOT}/lib/libcodec2.a)
  message(FATAL_ERROR "No static Codec2 in ${CODEC2_ROOT}")
endif()

add_library(codec2_static STATIC IMPORTED)
set_target_properties(codec2_static PROPERTIES IMPORTED_LOCATION ${CODEC2_ROOT}/lib/libcodec2.a)

add_library(rfdlcodec2 SHARED ${CMAKE_CURRENT_LIST_DIR}/../jni/rfdl_codec2_jni.c)
target_include_directories(rfdlcodec2 PRIVATE ${CODEC2_ROOT}/include ${JNI_INCLUDE_DIRS})
set_target_properties(rfdlcodec2 PROPERTIES PREFIX "lib")
if(WIN32)
  set_target_properties(rfdlcodec2 PROPERTIES PREFIX "")
  target_link_libraries(rfdlcodec2 codec2_static)
  target_link_options(rfdlcodec2 PRIVATE -static-libgcc -static)
else()
  target_link_libraries(rfdlcodec2 codec2_static m)
endif()
