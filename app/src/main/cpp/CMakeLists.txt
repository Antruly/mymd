# Throwaway prototype for issue #76 (native GL compositor spike).
# Not linked from the production preview path.
cmake_minimum_required(VERSION 3.22.1)
project(nativecompositor CXX)

add_library(nativecompositor SHARED native_compositor.cpp)

target_compile_features(nativecompositor PRIVATE cxx_std_17)
target_compile_options(nativecompositor PRIVATE -Wall -Wextra -Wno-unused-parameter)

target_link_libraries(nativecompositor
        PRIVATE
        android
        log
        jnigraphics
        EGL
        GLESv3)
