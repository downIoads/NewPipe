cmake_minimum_required(VERSION 3.22.1)
project(newpipe_bergamot LANGUAGES C CXX)

include(FetchContent)
# Fetch only the submodules used by CPU inference.
FetchContent_Declare(translatekit
    GIT_REPOSITORY https://github.com/marcosholgado/translate-kit.git
    GIT_TAG 2dcdcb1559ed405d65ae1ff1e786d3a5ebb933c4
    GIT_SUBMODULES third_party/cld2 third_party/translations
    GIT_SUBMODULES_RECURSE FALSE
    UPDATE_DISCONNECTED TRUE
    PATCH_COMMAND git -C third_party/translations submodule update --init --recursive
        --depth 1 inference/3rd_party/ssplit-cpp inference/marian-fork/src/3rd_party/intgemm
        inference/marian-fork/src/3rd_party/ruy inference/marian-fork/src/3rd_party/sentencepiece
        inference/marian-fork/src/3rd_party/simd_utils
        COMMAND bash scripts/apply-engine-patches.sh
        COMMAND git -C third_party/translations apply ${CMAKE_CURRENT_SOURCE_DIR}/android-inference.patch
    SOURCE_SUBDIR core)
set(TRANSLATEKIT_WITH_ENGINE ON)
set(GIT_SUBMODULE OFF CACHE BOOL "" FORCE)
set(USE_DOXYGEN OFF CACHE BOOL "" FORCE)
FetchContent_MakeAvailable(translatekit)

add_library(newpipe-bergamot SHARED bergamot_jni.cpp)
target_compile_features(newpipe-bergamot PRIVATE cxx_std_17)
target_link_libraries(newpipe-bergamot PRIVATE translatekit_core)
target_link_options(newpipe-bergamot PRIVATE "-Wl,--exclude-libs,ALL" "-Wl,-z,max-page-size=16384")
