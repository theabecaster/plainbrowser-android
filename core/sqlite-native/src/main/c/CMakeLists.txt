# Plain's own SQLite: the amalgamation and the JNI binding in one library. One set of flags for every platform, so the
# host tests run the same code as the phone (docs/plan/01, 2.5; docs/plan/04, D6).
#
# -DPLAIN_SANITIZE=address,undefined   builds it for the sanitizer run (host only)
cmake_minimum_required(VERSION 3.30)
project(plainsqlite C)

# SQLite 3.55.0, in the repository as it came: https://sqlite.org/2026/sqlite-amalgamation-3550000.zip, whose SHA3-256 on
# https://sqlite.org/download.html is d1ae05ff834bde94ce8d795034d3727ea12fae09711b96703539ba580b824214.
# Nobody edits it. Another version means new files and the hashes of those files here.
set(SQLITE_SOURCE ${CMAKE_CURRENT_SOURCE_DIR}/sqlite)
foreach(file_and_hash
        "sqlite3.c 0ec0baba5c3f7d2a1b50193495f90d4336bf218d7d10ee29af0c7dedf16d3156"
        "sqlite3.h f821ac60994e722952dafe717d3a6c46cb10092e4d2ae426f96b5012408dcbf2")
    separate_arguments(file_and_hash)
    list(POP_FRONT file_and_hash SQLITE_FILE SQLITE_SHA3)
    set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS ${SQLITE_SOURCE}/${SQLITE_FILE})
    file(SHA3_256 ${SQLITE_SOURCE}/${SQLITE_FILE} FOUND_SHA3)
    if(NOT FOUND_SHA3 STREQUAL SQLITE_SHA3)
        message(FATAL_ERROR "sqlite/${SQLITE_FILE} is not SQLite 3.55.0 as published: ${FOUND_SHA3}")
    endif()
endforeach()

add_library(plainsqlite SHARED ${SQLITE_SOURCE}/sqlite3.c plain_sqlite.c plain_text.c)
target_include_directories(plainsqlite PRIVATE ${SQLITE_SOURCE})
set_target_properties(plainsqlite PROPERTIES C_STANDARD 11 C_VISIBILITY_PRESET hidden)

target_compile_definitions(plainsqlite PRIVATE
    # One connection is never used by two threads at once: its serial view sees to that.
    SQLITE_THREADSAFE=2
    SQLITE_ENABLE_FTS5
    SQLITE_DEFAULT_WAL_SYNCHRONOUS=1
    # As the system's SQLite on iOS reports them (PRAGMA compile_options, and the PRAGMAs themselves).
    SQLITE_DEFAULT_MEMSTATUS=0
    # As the iPhone simulator answers for the browser's store. Messages turns it ON itself. A real iPhone is still to be asked.
    SQLITE_FAST_SECURE_DELETE
    SQLITE_DEFAULT_JOURNAL_SIZE_LIMIT=32768
    SQLITE_MAX_VARIABLE_NUMBER=500000
    SQLITE_ENABLE_MATH_FUNCTIONS
    SQLITE_HAVE_ISNAN
    # iOS turns double-quoted strings off at open, through its shim. Here they are never on.
    SQLITE_DQS=0
    # Android gives an app no folder that SQLite would find for temporary files, so they stay in memory.
    # 2, not 3: PRAGMA temp_store = FILE can still ask for a file, with a folder set (VACUUM of a large database).
    SQLITE_TEMP_STORE=2
    # Not used, and one way less into the library.
    SQLITE_OMIT_LOAD_EXTENSION
    SQLITE_OMIT_DEPRECATED
    SQLITE_OMIT_SHARED_CACHE)
target_compile_options(plainsqlite PRIVATE $<$<CONFIG:Release>:-O2>)
set_source_files_properties(plain_sqlite.c plain_text.c PROPERTIES
    COMPILE_OPTIONS "-Wall;-Wextra;-Werror;-Wno-unused-parameter")

if(ANDROID)
    # jni.h and libm come with the NDK. NDK 28 aligns to 16 KB by itself; written down so that an older one does too.
    target_link_libraries(plainsqlite PRIVATE m)
    target_link_options(plainsqlite PRIVATE -Wl,-z,max-page-size=16384 -Wl,--gc-sections)
else()
    # For the tests, which make allocations fail.
    target_sources(plainsqlite PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/../../faults/c/plain_faults.c)
    set(JAVA_HOME $ENV{JAVA_HOME} CACHE PATH "The JDK whose jni.h is used")
    if(APPLE)
        target_include_directories(plainsqlite SYSTEM PRIVATE ${JAVA_HOME}/include ${JAVA_HOME}/include/darwin
            ${JAVA_HOME}/libexec/openjdk.jdk/Contents/Home/include
            ${JAVA_HOME}/libexec/openjdk.jdk/Contents/Home/include/darwin)
    else()
        target_include_directories(plainsqlite SYSTEM PRIVATE ${JAVA_HOME}/include ${JAVA_HOME}/include/linux)
        target_link_libraries(plainsqlite PRIVATE m pthread)
    endif()
endif()

if(PLAIN_SANITIZE)
    target_compile_options(plainsqlite PRIVATE -fsanitize=${PLAIN_SANITIZE} -fno-omit-frame-pointer -g)
    target_link_options(plainsqlite PRIVATE -fsanitize=${PLAIN_SANITIZE})
endif()
