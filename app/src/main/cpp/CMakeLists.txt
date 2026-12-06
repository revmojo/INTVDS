# INTVDS native code: patched FreeIntv core + JNI frontend (GPLv2 or later).
cmake_minimum_required(VERSION 3.18)
project(intvds C)

set(FREEINTV_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/FreeIntv")
set(SRC "${FREEINTV_DIR}/src")
set(LRC "${SRC}/deps/libretro-common")

add_library(freeintv STATIC
    ${SRC}/libretro.c ${SRC}/intv.c ${SRC}/memory.c ${SRC}/cp1610.c ${SRC}/cart.c
    ${SRC}/controller.c ${SRC}/osd.c ${SRC}/ivoice.c ${SRC}/psg.c ${SRC}/stic.c
    ${SRC}/stb_image_impl.c
    ${LRC}/file/file_path.c ${LRC}/file/file_path_io.c
    ${LRC}/compat/compat_posix_string.c ${LRC}/compat/compat_snprintf.c
    ${LRC}/compat/compat_strl.c ${LRC}/compat/compat_strcasestr.c ${LRC}/compat/fopen_utf8.c
    ${LRC}/encodings/encoding_utf.c ${LRC}/streams/file_stream.c ${LRC}/string/stdstring.c
    ${LRC}/time/rtime.c ${LRC}/vfs/vfs_implementation.c)
target_include_directories(freeintv PUBLIC ${SRC} ${LRC}/include)
target_compile_definitions(freeintv PRIVATE __LIBRETRO__ HAVE_STRINGS_H RIGHTSHIFT_IS_SAR ANDROID)
target_compile_options(freeintv PRIVATE -O2 -fPIC -Wno-unused-variable -Wno-everything)

add_library(intvds SHARED intvds_jni.c)
target_compile_options(intvds PRIVATE -O2 -Wall)
target_link_libraries(intvds PRIVATE freeintv android log aaudio m EGL GLESv2)
target_link_options(intvds PRIVATE "-Wl,-z,max-page-size=16384")
