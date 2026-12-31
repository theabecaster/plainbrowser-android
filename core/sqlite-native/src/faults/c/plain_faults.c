// Lets a test make one allocation of SQLite's fail. Host builds only: CMakeLists.txt leaves it out for Android. Even there
// it does nothing unless PLAIN_SQLITE_FAULTS is set when the library loads, as Gradle does for tests.

#include <jni.h>
#include <stdlib.h>

#include "sqlite3.h"

static sqlite3_mem_methods real;

/// For the calling thread: which allocation from now on fails (0: none), and whether it did.
static _Thread_local int countdown;
static _Thread_local int hasFailed;

static int fails(void) {
    if (countdown == 0 || --countdown > 0) return 0;
    hasFailed = 1;
    return 1;
}

static void *allocate(int size) { return fails() ? NULL : real.xMalloc(size); }
static void *reallocate(void *memory, int size) { return fails() ? NULL : real.xRealloc(memory, size); }

/// SQLite takes another allocator only before its first use.
__attribute__((constructor)) static void install(void) {
    if (getenv("PLAIN_SQLITE_FAULTS") == NULL) return;
    if (sqlite3_config(SQLITE_CONFIG_GETMALLOC, &real) != SQLITE_OK) abort();
    sqlite3_mem_methods methods = real;
    methods.xMalloc = allocate;
    methods.xRealloc = reallocate;
    if (sqlite3_config(SQLITE_CONFIG_MALLOC, &methods) != SQLITE_OK) abort();
}

JNIEXPORT void JNICALL Java_com_plainbrowser_core_sqlite_Faults_arm(JNIEnv *env, jclass type, jint allocation) {
    countdown = allocation;
    hasFailed = 0;
}

/// Returns whether the allocation failed.
JNIEXPORT jboolean JNICALL Java_com_plainbrowser_core_sqlite_Faults_disarm(JNIEnv *env, jclass type) {
    countdown = 0;
    return hasFailed != 0;
}
