cmake_minimum_required(VERSION 3.22)
project(airreceiver_fairplay C)
set(UX third_party/uxplay/lib)
file(GLOB PLAYFAIR ${UX}/playfair/*.c)
add_library(airreceiver_fairplay SHARED fairplay_jni.c ${UX}/fairplay_playfair.c ${PLAYFAIR})
target_include_directories(airreceiver_fairplay PRIVATE ${UX})
# The upstream code type-puns freely; the asserts must not abort the app.
target_compile_options(airreceiver_fairplay PRIVATE -O2 -fno-strict-aliasing -fvisibility=hidden -DNDEBUG)
target_link_options(airreceiver_fairplay PRIVATE -Wl,-z,max-page-size=16384)
