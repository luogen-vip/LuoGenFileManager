cmake_minimum_required(VERSION 3.18)
project(unrarjni CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(CPA ${CMAKE_CURRENT_SOURCE_DIR}/unrar)

set(UNRAR_SRC
        ${CPA}/strlist.cpp ${CPA}/strfn.cpp ${CPA}/pathfn.cpp ${CPA}/smallfn.cpp
        ${CPA}/global.cpp ${CPA}/file.cpp ${CPA}/filefn.cpp ${CPA}/filcreat.cpp
        ${CPA}/archive.cpp ${CPA}/arcread.cpp ${CPA}/unicode.cpp ${CPA}/system.cpp
        ${CPA}/crypt.cpp ${CPA}/crc.cpp ${CPA}/rawread.cpp ${CPA}/encname.cpp
        ${CPA}/resource.cpp ${CPA}/match.cpp ${CPA}/timefn.cpp ${CPA}/rdwrfn.cpp
        ${CPA}/consio.cpp ${CPA}/options.cpp ${CPA}/errhnd.cpp ${CPA}/rarvm.cpp
        ${CPA}/secpassword.cpp ${CPA}/rijndael.cpp ${CPA}/getbits.cpp ${CPA}/sha1.cpp
        ${CPA}/sha256.cpp ${CPA}/blake2s.cpp ${CPA}/hash.cpp ${CPA}/extinfo.cpp
        ${CPA}/extract.cpp ${CPA}/volume.cpp ${CPA}/list.cpp ${CPA}/find.cpp
        ${CPA}/unpack.cpp ${CPA}/headers.cpp ${CPA}/threadpool.cpp ${CPA}/rs16.cpp
        ${CPA}/cmddata.cpp ${CPA}/ui.cpp ${CPA}/largepage.cpp
        ${CPA}/filestr.cpp ${CPA}/scantree.cpp ${CPA}/dll.cpp ${CPA}/qopen.cpp)

add_library(unrarjni SHARED unrar_jni.cpp unrar_core.cpp ${UNRAR_SRC})

target_compile_definitions(unrarjni PRIVATE
        _FILE_OFFSET_BITS=64
        _LARGEFILE_SOURCE
        RARDLL
        _UNIX
        RAR_SMP
        lutimes=utimes)

target_include_directories(unrarjni PRIVATE ${CPA})

find_library(log-lib log)
target_link_libraries(unrarjni ${log-lib})

# ---------- 内置 libretro 模拟器前端 ----------
add_library(rgplayer SHARED retro.cpp)
set_target_properties(rgplayer PROPERTIES CXX_STANDARD 17)
find_library(egl-lib EGL)
find_library(gles-lib GLESv2)
find_library(android-lib android)
target_link_libraries(rgplayer ${log-lib} ${android-lib} ${egl-lib} ${gles-lib} dl)
