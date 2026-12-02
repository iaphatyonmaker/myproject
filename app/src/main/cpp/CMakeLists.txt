cmake_minimum_required(VERSION 3.22.1)
project("vibe_dsp" C)

add_library(vibe_dsp SHARED parametric_eq.c dsd_decoder.c usb_direct.c convolver.c)

target_compile_options(vibe_dsp PRIVATE -O2)

target_link_libraries(vibe_dsp
        android
        log)
