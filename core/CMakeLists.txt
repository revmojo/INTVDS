# INTVDS core build (GPLv2 or later, same as FreeIntv).
# Builds the patched FreeIntv core as libfreeintv_libretro.so plus the
# headless_runner test tool. Works with the Android NDK toolchain file
# (see build_android.sh) and with a plain desktop compiler.
cmake_minimum_required(VERSION 3.18)
project(intvds_core C)

set(FREEINTV_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../FreeIntv" CACHE PATH "Patched FreeIntv checkout")
set(SRC "${FREEINTV_DIR}/src")
set(LRC "${SRC}/deps/libretro-common")

add_library(freeintv_libretro SHARED
    ${SRC}/libretro.c ${SRC}/intv.c ${SRC}/memory.c ${SRC}/cp1610.c ${SRC}/cart.c
    ${SRC}/controller.c ${SRC}/osd.c ${SRC}/ivoice.c ${SRC}/psg.c ${SRC}/stic.c
    ${SRC}/stb_image_impl.c
    ${LRC}/file/file_path.c ${LRC}/file/file_path_io.c
    ${LRC}/compat/compat_posix_string.c ${LRC}/compat/compat_snprintf.c
    ${LRC}/compat/compat_strl.c ${LRC}/compat/compat_strcasestr.c ${LRC}/compat/fopen_utf8.c
    ${LRC}/encodings/encoding_utf.c ${LRC}/streams/file_stream.c ${LRC}/string/stdstring.c
    ${LRC}/time/rtime.c ${LRC}/vfs/vfs_implementation.c)
set_target_properties(freeintv_libretro PROPERTIES PREFIX "lib" C_VISIBILITY_PRESET default)
target_include_directories(freeintv_libretro PRIVATE ${SRC} ${LRC}/include)
target_compile_definitions(freeintv_libretro PRIVATE __LIBRETRO__ HAVE_STRINGS_H RIGHTSHIFT_IS_SAR $<$<BOOL:${ANDROID}>:ANDROID>)
target_compile_options(freeintv_libretro PRIVATE -O2 -fPIC -Wno-unused-variable)
target_link_options(freeintv_libretro PRIVATE "-Wl,--version-script=${FREEINTV_DIR}/link.T" "-Wl,--no-undefined")
target_link_libraries(freeintv_libretro PRIVATE m)
if(ANDROID)
    # 16 KB page alignment (required for new Play Store apps from Android 15 on; harmless on the Thor's Android 13)
    target_link_options(freeintv_libretro PRIVATE "-Wl,-z,max-page-size=16384")
    target_link_libraries(freeintv_libretro PRIVATE log)
endif()

add_executable(headless_runner harness/headless_runner.c)
target_include_directories(headless_runner PRIVATE ${LRC}/include)
target_link_libraries(headless_runner PRIVATE ${CMAKE_DL_LIBS})
