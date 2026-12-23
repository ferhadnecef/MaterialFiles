cmake_minimum_required(VERSION 3.6)

project(MaterialFiles C CXX)

set(CMAKE_CXX_STANDARD 14)

add_library(hiddenapi SHARED
        src/main/jni/hiddenapi.c)
target_compile_options(hiddenapi
        PRIVATE
        -Wall
        -Werror)

find_library(LOG_LIBRARY log)
add_library(syscall SHARED
        src/main/jni/syscall.c)
target_compile_options(syscall
        PRIVATE
        -Wall
        -Werror)
target_link_libraries(syscall
        PRIVATE
        ${LOG_LIBRARY})

add_library(unrar_jni SHARED
        src/main/jni/unrar_jni.cpp
        src/main/jni/unrar/strlist.cpp
        src/main/jni/unrar/strfn.cpp
        src/main/jni/unrar/pathfn.cpp
        src/main/jni/unrar/smallfn.cpp
        src/main/jni/unrar/global.cpp
        src/main/jni/unrar/file.cpp
        src/main/jni/unrar/filefn.cpp
        src/main/jni/unrar/filcreat.cpp
        src/main/jni/unrar/archive.cpp
        src/main/jni/unrar/arcread.cpp
        src/main/jni/unrar/unicode.cpp
        src/main/jni/unrar/system.cpp
        src/main/jni/unrar/crypt.cpp
        src/main/jni/unrar/crc.cpp
        src/main/jni/unrar/rawread.cpp
        src/main/jni/unrar/encname.cpp
        src/main/jni/unrar/resource.cpp
        src/main/jni/unrar/match.cpp
        src/main/jni/unrar/timefn.cpp
        src/main/jni/unrar/rdwrfn.cpp
        src/main/jni/unrar/consio.cpp
        src/main/jni/unrar/options.cpp
        src/main/jni/unrar/errhnd.cpp
        src/main/jni/unrar/rarvm.cpp
        src/main/jni/unrar/secpassword.cpp
        src/main/jni/unrar/rijndael.cpp
        src/main/jni/unrar/getbits.cpp
        src/main/jni/unrar/sha1.cpp
        src/main/jni/unrar/sha256.cpp
        src/main/jni/unrar/blake2s.cpp
        src/main/jni/unrar/hash.cpp
        src/main/jni/unrar/extinfo.cpp
        src/main/jni/unrar/extract.cpp
        src/main/jni/unrar/volume.cpp
        src/main/jni/unrar/list.cpp
        src/main/jni/unrar/find.cpp
        src/main/jni/unrar/unpack.cpp
        src/main/jni/unrar/headers.cpp
        src/main/jni/unrar/threadpool.cpp
        src/main/jni/unrar/rs16.cpp
        src/main/jni/unrar/cmddata.cpp
        src/main/jni/unrar/ui.cpp
        src/main/jni/unrar/filestr.cpp
        src/main/jni/unrar/scantree.cpp
        src/main/jni/unrar/dll.cpp
        src/main/jni/unrar/qopen.cpp)
target_compile_definitions(unrar_jni
        PRIVATE
        RARDLL
        SILENT
        _UNIX)
target_compile_options(unrar_jni
        PRIVATE
        -Wno-everything)
target_link_libraries(unrar_jni
        PRIVATE
        ${LOG_LIBRARY})
