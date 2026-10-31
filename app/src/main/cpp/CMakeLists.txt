cmake_minimum_required(VERSION 3.12)

include_directories(
        ${CMAKE_CURRENT_LIST_DIR}/opus/include
)

find_package(shadowhook REQUIRED CONFIG)
add_subdirectory(opus)
# Un seul client natif pour les deux architectures (meme structure que CAMPINA) :
# moteur GTA SA 2.10 (libGTASA.so) en armeabi-v7a ET en arm64-v8a.
# Les offsets 32/64 bits sont choisis par VER_x32 (defini dans samp/CMakeLists.txt).
add_subdirectory(samp)

target_compile_options(opus PRIVATE -O3)
