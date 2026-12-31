// The JNI half of Plain's SQLite layer: thin calls over the C API, and what would cost a crossing for each row if Kotlin
// did it (the hooks, the authorizer). The rules are in Kotlin. SQLiteNative.kt describes each call.
//
// - Nothing here throws a Java exception, except OutOfMemoryError for a string or an array. Results are SQLite's codes.
//   With an exception pending no further JNI call is made, except those that clear it or free a reference.
// - A connection and its statements are used by one thread at a time (SQLITE_THREADSAFE=2). Only `interrupt` may come from
//   another thread; Kotlin's OperationCancellation keeps it away from a connection that closes.
// - Every SQLite call takes a NULL statement (it answers SQLITE_MISUSE or an empty value), so a statement that Kotlin
//   finalized, whose handle is 0 there, is harmless.

#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include "plain_text.h"
#include "sqlite3.h"

enum { OBSERVED_TABLES = 64 };

// How SQLite last ended a transaction, as its hooks report it. The last hook wins: a statement that SQLite prepares again
// outside a transaction rolls its first attempt back and commits the second.
enum { ENDED_NONE = 0, ENDED_COMMIT = 1, ENDED_ROLLBACK = 2 };

// What the authorizer learns while one of Plain's statements is compiled. All of it depends on the text only.
enum {
    INVALIDATES_SCHEMA = 1,
    BEGINS = 2,
    COMMITS = 4,
    ROLLS_BACK = 8,
    IS_QUERY_ONLY_PRAGMA = 16,
};

typedef struct {
    sqlite3 *db;
    /// Observed table names, by slot. A slot keeps its place, so its bit in `dirty` keeps its meaning.
    char *observed[OBSERVED_TABLES];
    int observedEnd;
    uint64_t dirty;
    int ended;
    /// Of the statement that is being compiled.
    int metadata;
    /// It is a DROP: its DELETE on the dropped table is allowed.
    int isDrop;
    jobject trace;
    /// Of a stranger's file: how many more times SQLite may ask whether to go on, and after them until which moment of its thread's work.
    int turns;
    int64_t deadline;
} Connection;

static JavaVM *vm;
static struct {
    jclass longClass, doubleClass, stringClass, bytesClass, failureClass;
    jmethodID longValueOf, longValue, doubleValueOf, doubleValue;
    jfieldID failureCode, failureMessage;
    jclass objectClass;
    jmethodID functionCall, traceStatement;
} java;

static JNIEnv *current_env(void) {
    JNIEnv *env = NULL;
    (*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6);
    return env;
}

static Connection *connection_of(jlong handle) { return (Connection *)(intptr_t)handle; }
static sqlite3_stmt *statement_of(jlong handle) { return (sqlite3_stmt *)(intptr_t)handle; }

/// A result code with what Kotlin has to know after a statement ended, so that it needs no more crossings: bit 24 is
/// autocommit, bits 25 and 26 how a transaction ended since the last such result.
static jint ended_result(Connection *connection, int code) {
    jint result = code | (sqlite3_get_autocommit(connection->db) ? 1 << 24 : 0) | connection->ended << 25;
    connection->ended = ENDED_NONE;
    return result;
}

// MARK: Hooks and authorizer

static int observed_slot(const Connection *connection, const char *table) {
    for (int slot = 0; slot < connection->observedEnd; slot++) {
        const char *name = connection->observed[slot];
        if (name != NULL && sqlite3_stricmp(name, table) == 0) return slot;
    }
    return -1;
}

static void on_update(void *context, int operation, const char *schema, const char *table, sqlite3_int64 rowID) {
    Connection *connection = context;
    int slot = observed_slot(connection, table);
    if (slot >= 0) connection->dirty |= (uint64_t)1 << slot;
}

static int on_commit(void *context) {
    ((Connection *)context)->ended = ENDED_COMMIT;
    return 0;
}

static void on_rollback(void *context) { ((Connection *)context)->ended = ENDED_ROLLBACK; }

static int authorize(void *context, int action, const char *first, const char *second, const char *schema, const char *trigger) {
    Connection *connection = context;
    switch (action) {
        case SQLITE_DROP_TABLE:
        case SQLITE_DROP_VTABLE:
        case SQLITE_DROP_TEMP_TABLE:
        case SQLITE_DROP_INDEX:
        case SQLITE_DROP_TEMP_INDEX:
        case SQLITE_DROP_VIEW:
        case SQLITE_DROP_TEMP_VIEW:
        case SQLITE_DROP_TRIGGER:
        case SQLITE_DROP_TEMP_TRIGGER:
            connection->isDrop = 1;
            connection->metadata |= INVALIDATES_SCHEMA;
            break;
        case SQLITE_ATTACH:
        case SQLITE_DETACH:
        case SQLITE_ALTER_TABLE:
        case SQLITE_CREATE_INDEX:
        case SQLITE_CREATE_TABLE:
        case SQLITE_CREATE_TEMP_INDEX:
        case SQLITE_CREATE_TEMP_TABLE:
        case SQLITE_CREATE_TEMP_TRIGGER:
        case SQLITE_CREATE_TEMP_VIEW:
        case SQLITE_CREATE_TRIGGER:
        case SQLITE_CREATE_VIEW:
        case SQLITE_CREATE_VTABLE:
            connection->metadata |= INVALIDATES_SCHEMA;
            break;
        case SQLITE_DELETE:
            // "Ignore" turns off the shortcut that empties a whole table at once, for observed tables only, so the update
            // hook sees every deleted row.
            if (!connection->isDrop && first != NULL && strncmp(first, "sqlite_", 7) != 0 && observed_slot(connection, first) >= 0) {
                return SQLITE_IGNORE;
            }
            break;
        case SQLITE_TRANSACTION:
            if (first == NULL) break;
            if (strcmp(first, "BEGIN") == 0) connection->metadata |= BEGINS;
            if (strcmp(first, "COMMIT") == 0) connection->metadata |= COMMITS;
            if (strcmp(first, "ROLLBACK") == 0) connection->metadata |= ROLLS_BACK;
            break;
        case SQLITE_PRAGMA:
            if (first != NULL && sqlite3_stricmp(first, "query_only") == 0) connection->metadata |= IS_QUERY_ONLY_PRAGMA;
            break;
        default:
            break;
    }
    return SQLITE_OK;
}

// MARK: Connection

static jstring version(JNIEnv *env, jclass type) { return (*env)->NewStringUTF(env, sqlite3_libversion()); }

static jstring error_string(JNIEnv *env, jclass type, jint code) { return (*env)->NewStringUTF(env, sqlite3_errstr(code)); }

static jint open_connection(JNIEnv *env, jclass type, jstring path, jint flags, jboolean tracksChanges, jlongArray out) {
    PlainText name;
    if (!plain_text_init(env, &name, path)) return SQLITE_NOMEM;
    // Allocated by SQLite, as everything here, so that the tests can make it fail.
    Connection *connection = sqlite3_malloc64(sizeof *connection);
    if (connection == NULL) {
        plain_text_free(&name);
        return SQLITE_NOMEM;
    }
    memset(connection, 0, sizeof *connection);
    int code = sqlite3_open_v2(name.bytes, &connection->db, flags | SQLITE_OPEN_NOMUTEX | SQLITE_OPEN_EXRESCODE, NULL);
    plain_text_free(&name);
    if (code == SQLITE_OK) {
        sqlite3_set_authorizer(connection->db, authorize, connection);
        if (tracksChanges) {
            sqlite3_update_hook(connection->db, on_update, connection);
            sqlite3_commit_hook(connection->db, on_commit, connection);
            sqlite3_rollback_hook(connection->db, on_rollback, connection);
        }
    }
    // Also after an error: the message is read from it, then it is closed.
    jlong handle = (jlong)(intptr_t)connection;
    (*env)->SetLongArrayRegion(env, out, 0, 1, &handle);
    if ((*env)->ExceptionCheck(env)) {
        sqlite3_close(connection->db);
        sqlite3_free(connection);
    }
    return code;
}

/// `sqlite3_close`, not `_v2`, so that a leaked statement shows up as SQLITE_BUSY.
static jint close_connection(JNIEnv *env, jclass type, jlong handle) {
    Connection *connection = connection_of(handle);
    int code = sqlite3_close(connection->db);
    if (code != SQLITE_OK) return code;
    for (int slot = 0; slot < connection->observedEnd; slot++) sqlite3_free(connection->observed[slot]);
    if (connection->trace != NULL) (*env)->DeleteGlobalRef(env, connection->trace);
    sqlite3_free(connection);
    return SQLITE_OK;
}

static jstring error_message(JNIEnv *env, jclass type, jlong handle) {
    const char *message = sqlite3_errmsg(connection_of(handle)->db);
    return plain_string(env, (const unsigned char *)message, strlen(message));
}

static void busy_timeout(JNIEnv *env, jclass type, jlong handle, jint milliseconds) {
    sqlite3_busy_timeout(connection_of(handle)->db, milliseconds);
}

static void keep_log(JNIEnv *env, jclass type, jlong handle) {
    sqlite3_db_config(connection_of(handle)->db, SQLITE_DBCONFIG_NO_CKPT_ON_CLOSE, 1, NULL);
}

/// The time this thread has worked, in nanoseconds. Not the time of day: Android may stop the process in between.
static int64_t thread_time(void) {
    struct timespec now;
    if (clock_gettime(CLOCK_THREAD_CPUTIME_ID, &now) != 0) return INT64_MAX;
    return (int64_t)now.tv_sec * 1000000000 + now.tv_nsec;
}

static int is_too_long(void *context) {
    Connection *connection = context;
    if (connection->turns > 0) return --connection->turns == 0;
    return thread_time() >= connection->deadline;
}

/// For a file that a stranger made: nothing in its schema runs, no value or row in it is longer than `longest` bytes, no statement of its schema
/// longer than `longestSQL`, and SQLite gives up after `turns` times a hundred steps, unless `allow_time` comes before.
static jint distrust(JNIEnv *env, jclass type, jlong handle, jint longest, jint longestSQL, jint turns) {
    Connection *connection = connection_of(handle);
    sqlite3 *db = connection->db;
    int code = sqlite3_db_config(db, SQLITE_DBCONFIG_DEFENSIVE, 1, NULL);
    if (code == SQLITE_OK) code = sqlite3_db_config(db, SQLITE_DBCONFIG_TRUSTED_SCHEMA, 0, NULL);
    if (code == SQLITE_OK) code = sqlite3_db_config(db, SQLITE_DBCONFIG_ENABLE_TRIGGER, 0, NULL);
    if (code == SQLITE_OK) code = sqlite3_db_config(db, SQLITE_DBCONFIG_ENABLE_VIEW, 0, NULL);
    sqlite3_limit(db, SQLITE_LIMIT_LENGTH, longest);
    sqlite3_limit(db, SQLITE_LIMIT_SQL_LENGTH, longestSQL);
    connection->turns = turns;
    sqlite3_progress_handler(db, 100, is_too_long, connection);
    return code;
}

/// From now on a stranger's file has this much of the calling thread's work instead.
static void allow_time(JNIEnv *env, jclass type, jlong handle, jlong nanoseconds) {
    Connection *connection = connection_of(handle);
    connection->turns = 0;
    connection->deadline = thread_time() + nanoseconds;
}

static void interrupt_connection(JNIEnv *env, jclass type, jlong handle) { sqlite3_interrupt(connection_of(handle)->db); }

static jint changes(JNIEnv *env, jclass type, jlong handle) { return sqlite3_changes(connection_of(handle)->db); }

static jint total_changes(JNIEnv *env, jclass type, jlong handle) { return sqlite3_total_changes(connection_of(handle)->db); }

static jlong last_insert_row_id(JNIEnv *env, jclass type, jlong handle) {
    return sqlite3_last_insert_rowid(connection_of(handle)->db);
}

static jint checkpoint(JNIEnv *env, jclass type, jlong handle, jint mode) {
    int frames = -1, moved = -1;
    return sqlite3_wal_checkpoint_v2(connection_of(handle)->db, "main", mode, &frames, &moved);
}

static void release_memory(JNIEnv *env, jclass type, jlong handle) {
    sqlite3_db_release_memory(connection_of(handle)->db);
}

static jlong cache_bytes(JNIEnv *env, jclass type, jlong handle) {
    int current = 0, highest = 0;
    sqlite3_db_status(connection_of(handle)->db, SQLITE_DBSTATUS_CACHE_USED, &current, &highest, 0);
    return current;
}

// MARK: Observed tables

static jint set_observed_table(JNIEnv *env, jclass type, jlong handle, jint slot, jstring name) {
    Connection *connection = connection_of(handle);
    if (slot < 0 || slot >= OBSERVED_TABLES) return SQLITE_RANGE;
    char *copy = NULL;
    if (name != NULL) {
        PlainText text;
        if (!plain_text_init(env, &text, name)) return SQLITE_NOMEM;
        copy = sqlite3_mprintf("%s", text.bytes);
        plain_text_free(&text);
        if (copy == NULL) return SQLITE_NOMEM;
    }
    sqlite3_free(connection->observed[slot]);
    connection->observed[slot] = copy;
    connection->dirty &= ~((uint64_t)1 << slot);
    if (copy != NULL && slot >= connection->observedEnd) connection->observedEnd = slot + 1;
    while (connection->observedEnd > 0 && connection->observed[connection->observedEnd - 1] == NULL) connection->observedEnd--;
    return SQLITE_OK;
}

static jlong take_dirty(JNIEnv *env, jclass type, jlong handle) {
    Connection *connection = connection_of(handle);
    jlong dirty = (jlong)connection->dirty;
    connection->dirty = 0;
    return dirty;
}

// MARK: Functions

static jobject java_value(JNIEnv *env, sqlite3_value *value) {
    switch (sqlite3_value_type(value)) {
        case SQLITE_INTEGER:
            return (*env)->CallStaticObjectMethod(env, java.longClass, java.longValueOf, (jlong)sqlite3_value_int64(value));
        case SQLITE_FLOAT:
            return (*env)->CallStaticObjectMethod(env, java.doubleClass, java.doubleValueOf, sqlite3_value_double(value));
        case SQLITE_TEXT: {
            const unsigned char *bytes = sqlite3_value_text(value);
            return bytes == NULL ? NULL : plain_string(env, bytes, (size_t)sqlite3_value_bytes(value));
        }
        case SQLITE_BLOB: {
            const void *bytes = sqlite3_value_blob(value);
            jsize count = sqlite3_value_bytes(value);
            jbyteArray array = (*env)->NewByteArray(env, count);
            if (array != NULL && count > 0) (*env)->SetByteArrayRegion(env, array, 0, count, bytes);
            return array;
        }
        default:
            return NULL;
    }
}

static void result_from_java(JNIEnv *env, sqlite3_context *context, jobject value) {
    if (value == NULL) {
        sqlite3_result_null(context);
    } else if ((*env)->IsInstanceOf(env, value, java.longClass)) {
        jlong integer = (*env)->CallLongMethod(env, value, java.longValue);
        if (!(*env)->ExceptionCheck(env)) sqlite3_result_int64(context, integer);
    } else if ((*env)->IsInstanceOf(env, value, java.doubleClass)) {
        jdouble real = (*env)->CallDoubleMethod(env, value, java.doubleValue);
        if (!(*env)->ExceptionCheck(env)) sqlite3_result_double(context, real);
    } else if ((*env)->IsInstanceOf(env, value, java.stringClass)) {
        PlainText text;
        if (!plain_text_init(env, &text, value)) {
            sqlite3_result_error_nomem(context);
            return;
        }
        int isAllocated = plain_text_is_allocated(&text);
        sqlite3_result_text64(context, text.bytes, text.count, isAllocated ? sqlite3_free : SQLITE_TRANSIENT, SQLITE_UTF8);
    } else if ((*env)->IsInstanceOf(env, value, java.bytesClass)) {
        jsize count = (*env)->GetArrayLength(env, value);
        void *bytes = sqlite3_malloc64((sqlite3_uint64)count + 1);
        if (bytes == NULL) {
            sqlite3_result_error_nomem(context);
            return;
        }
        (*env)->GetByteArrayRegion(env, value, 0, count, bytes);
        sqlite3_result_blob64(context, bytes, (sqlite3_uint64)count, sqlite3_free);
    } else if ((*env)->IsInstanceOf(env, value, java.failureClass)) {
        jstring message = (*env)->GetObjectField(env, value, java.failureMessage);
        PlainText text;
        if (message != NULL && plain_text_init(env, &text, message)) {
            sqlite3_result_error(context, text.bytes, (int)text.count);
            plain_text_free(&text);
        }
        // After the message: `sqlite3_result_error` sets the code too.
        sqlite3_result_error_code(context, (*env)->GetIntField(env, value, java.failureCode));
    } else {
        sqlite3_result_error(context, "a function returned a value that SQLite cannot hold", -1);
    }
}

static void call_function(sqlite3_context *context, int count, sqlite3_value **values) {
    JNIEnv *env = current_env();
    // One step may call a function for every row, and JNI frees local references only when the step returns.
    if (env == NULL || (*env)->PushLocalFrame(env, count + 8) != 0) {
        if (env != NULL) (*env)->ExceptionClear(env);
        sqlite3_result_error_nomem(context);
        return;
    }
    jobject result = NULL;
    jobjectArray arguments = (*env)->NewObjectArray(env, count, java.objectClass, NULL);
    for (int i = 0; arguments != NULL && i < count && !(*env)->ExceptionCheck(env); i++) {
        jobject value = java_value(env, values[i]);
        if (!(*env)->ExceptionCheck(env)) (*env)->SetObjectArrayElement(env, arguments, i, value);
    }
    if (!(*env)->ExceptionCheck(env)) {
        result = (*env)->CallObjectMethod(env, (jobject)sqlite3_user_data(context), java.functionCall, arguments);
    }
    if (!(*env)->ExceptionCheck(env)) result_from_java(env, context, result);
    // Kotlin's side catches everything and returns a failure, so what is left is a VM out of memory.
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        sqlite3_result_error_nomem(context);
    }
    (*env)->PopLocalFrame(env, NULL);
}

static void free_function(void *function) {
    JNIEnv *env = current_env();
    if (env != NULL) (*env)->DeleteGlobalRef(env, function);
}

static jint create_function(
    JNIEnv *env, jclass type, jlong handle, jstring name, jint argumentCount, jboolean isDeterministic, jobject function
) {
    PlainText text;
    if (!plain_text_init(env, &text, name)) return SQLITE_NOMEM;
    jobject kept = (*env)->NewGlobalRef(env, function);
    int code = SQLITE_NOMEM;
    if (kept != NULL) {
        // SQLite calls free_function when this fails too.
        code = sqlite3_create_function_v2(
            connection_of(handle)->db, text.bytes, argumentCount, SQLITE_UTF8 | (isDeterministic ? SQLITE_DETERMINISTIC : 0),
            kept, call_function, NULL, NULL, free_function
        );
    }
    plain_text_free(&text);
    return code;
}

// MARK: Trace (tests)

static int on_trace(unsigned kind, void *context, void *statement, void *unexpanded) {
    Connection *connection = context;
    JNIEnv *env = current_env();
    if (env == NULL) return 0;
    if ((*env)->PushLocalFrame(env, 4) != 0) {
        (*env)->ExceptionClear(env);
        return 0;
    }
    const char *sql = unexpanded;
    char *expanded = strncmp(sql, "--", 2) == 0 ? NULL : sqlite3_expanded_sql(statement);
    jstring text = plain_string(env, (const unsigned char *)sql, strlen(sql));
    jstring values = text;
    if (text != NULL && expanded != NULL) values = plain_string(env, (const unsigned char *)expanded, strlen(expanded));
    sqlite3_free(expanded);
    if (text != NULL && values != NULL) (*env)->CallVoidMethod(env, connection->trace, java.traceStatement, text, values);
    (*env)->ExceptionClear(env);
    (*env)->PopLocalFrame(env, NULL);
    return 0;
}

static void set_trace(JNIEnv *env, jclass type, jlong handle, jobject trace) {
    Connection *connection = connection_of(handle);
    sqlite3_trace_v2(connection->db, 0, NULL, NULL);
    if (connection->trace != NULL) (*env)->DeleteGlobalRef(env, connection->trace);
    connection->trace = trace == NULL ? NULL : (*env)->NewGlobalRef(env, trace);
    if (trace != NULL && connection->trace == NULL) plain_throw_out_of_memory(env);
    if (connection->trace != NULL) sqlite3_trace_v2(connection->db, SQLITE_TRACE_STMT, on_trace, connection);
}

// MARK: Statements

static jint prepare(JNIEnv *env, jclass type, jlong handle, jbyteArray sql, jint offset, jboolean isPersistent, jlongArray out) {
    Connection *connection = connection_of(handle);
    jsize count = (*env)->GetArrayLength(env, sql) - offset;
    if (offset < 0 || count < 0) return SQLITE_MISUSE;
    char *text = sqlite3_malloc64((sqlite3_uint64)count + 1);
    if (text == NULL) return SQLITE_NOMEM;
    (*env)->GetByteArrayRegion(env, sql, offset, count, (jbyte *)text);
    text[count] = 0;
    sqlite3_stmt *statement = NULL;
    const char *tail = text;
    connection->metadata = 0;
    connection->isDrop = 0;
    int code = sqlite3_prepare_v3(connection->db, text, count + 1, isPersistent ? SQLITE_PREPARE_PERSISTENT : 0, &statement, &tail);
    jlong results[3] = {(jlong)(intptr_t)statement, offset + (tail - text), connection->metadata};
    sqlite3_free(text);
    (*env)->SetLongArrayRegion(env, out, 0, 3, results);
    if ((*env)->ExceptionCheck(env)) sqlite3_finalize(statement);
    return code;
}

static void finalize_statement(JNIEnv *env, jclass type, jlong statement) { sqlite3_finalize(statement_of(statement)); }

static jint step(JNIEnv *env, jclass type, jlong handle, jlong statement) {
    // A step may compile the statement again by itself.
    connection_of(handle)->isDrop = 0;
    int code = sqlite3_step(statement_of(statement));
    return code == SQLITE_ROW ? code : ended_result(connection_of(handle), code);
}

/// SQLite's code is that of the last step once more, or an error of its own: a statement that was stopped on a row and
/// writes (INSERT ... RETURNING) ends its transaction here.
static jint reset(JNIEnv *env, jclass type, jlong handle, jlong statement) {
    int code = sqlite3_reset(statement_of(statement));
    return ended_result(connection_of(handle), code);
}

static jboolean is_busy(JNIEnv *env, jclass type, jlong statement) { return sqlite3_stmt_busy(statement_of(statement)) != 0; }

static jboolean is_read_only(JNIEnv *env, jclass type, jlong statement) {
    return sqlite3_stmt_readonly(statement_of(statement)) != 0;
}

static jint parameter_count(JNIEnv *env, jclass type, jlong statement) {
    return sqlite3_bind_parameter_count(statement_of(statement));
}

static jstring parameter_name(JNIEnv *env, jclass type, jlong statement, jint index) {
    const char *name = sqlite3_bind_parameter_name(statement_of(statement), index);
    return name == NULL ? NULL : plain_string(env, (const unsigned char *)name, strlen(name));
}

static jint bind_null(JNIEnv *env, jclass type, jlong statement, jint index) {
    return sqlite3_bind_null(statement_of(statement), index);
}

static jint bind_long(JNIEnv *env, jclass type, jlong statement, jint index, jlong value) {
    return sqlite3_bind_int64(statement_of(statement), index, value);
}

static jint bind_double(JNIEnv *env, jclass type, jlong statement, jint index, jdouble value) {
    return sqlite3_bind_double(statement_of(statement), index, value);
}

static jint bind_text(JNIEnv *env, jclass type, jlong statement, jint index, jstring value) {
    PlainText text;
    if (!plain_text_init(env, &text, value)) return SQLITE_NOMEM;
    int isAllocated = plain_text_is_allocated(&text);
    // SQLite frees an allocated text itself, also when the call fails.
    return sqlite3_bind_text64(
        statement_of(statement), index, text.bytes, text.count, isAllocated ? sqlite3_free : SQLITE_TRANSIENT, SQLITE_UTF8
    );
}

static jint bind_blob(JNIEnv *env, jclass type, jlong statement, jint index, jbyteArray value) {
    jsize count = (*env)->GetArrayLength(env, value);
    // One byte more: an empty blob needs an address too, or SQLite would bind NULL.
    void *bytes = sqlite3_malloc64((sqlite3_uint64)count + 1);
    if (bytes == NULL) return SQLITE_NOMEM;
    (*env)->GetByteArrayRegion(env, value, 0, count, bytes);
    return sqlite3_bind_blob64(statement_of(statement), index, bytes, (sqlite3_uint64)count, sqlite3_free);
}

// MARK: Columns, one at a time

static jint column_count(JNIEnv *env, jclass type, jlong statement) { return sqlite3_column_count(statement_of(statement)); }

static jstring column_name(JNIEnv *env, jclass type, jlong statement, jint column) {
    const char *name = sqlite3_column_name(statement_of(statement), column);
    return name == NULL ? NULL : plain_string(env, (const unsigned char *)name, strlen(name));
}

static jint column_type(JNIEnv *env, jclass type, jlong statement, jint column) {
    return sqlite3_column_type(statement_of(statement), column);
}

static jlong column_long(JNIEnv *env, jclass type, jlong statement, jint column) {
    return sqlite3_column_int64(statement_of(statement), column);
}

static jdouble column_double(JNIEnv *env, jclass type, jlong statement, jint column) {
    return sqlite3_column_double(statement_of(statement), column);
}

static jstring column_text(JNIEnv *env, jclass type, jlong statement, jint column) {
    // The text first, then its size: the first call may convert the value.
    const unsigned char *bytes = sqlite3_column_text(statement_of(statement), column);
    return bytes == NULL ? NULL : plain_string(env, bytes, (size_t)sqlite3_column_bytes(statement_of(statement), column));
}

static jbyteArray column_blob(JNIEnv *env, jclass type, jlong statement, jint column) {
    const void *bytes = sqlite3_column_blob(statement_of(statement), column);
    // A blob of no bytes has no address. Only the type tells it from NULL.
    if (bytes == NULL && sqlite3_column_type(statement_of(statement), column) == SQLITE_NULL) return NULL;
    jsize count = sqlite3_column_bytes(statement_of(statement), column);
    jbyteArray array = (*env)->NewByteArray(env, count);
    if (array != NULL && count > 0) (*env)->SetByteArrayRegion(env, array, 0, count, bytes);
    return array;
}

// MARK: Registration

#define TYPE(name) "com/plainbrowser/core/sqlitenative/" name
#define STRING "Ljava/lang/String;"
#define METHOD(name, signature, function) {(char *)name, (char *)signature, (void *)function}

static const JNINativeMethod methods[] = {
    METHOD("version", "()" STRING, version),
    METHOD("errorString", "(I)" STRING, error_string),
    METHOD("open", "(" STRING "IZ[J)I", open_connection),
    METHOD("close", "(J)I", close_connection),
    METHOD("errorMessage", "(J)" STRING, error_message),
    METHOD("busyTimeout", "(JI)V", busy_timeout),
    METHOD("keepLog", "(J)V", keep_log),
    METHOD("distrust", "(JIII)I", distrust),
    METHOD("allowTime", "(JJ)V", allow_time),
    METHOD("interrupt", "(J)V", interrupt_connection),
    METHOD("changes", "(J)I", changes),
    METHOD("totalChanges", "(J)I", total_changes),
    METHOD("lastInsertRowID", "(J)J", last_insert_row_id),
    METHOD("checkpoint", "(JI)I", checkpoint),
    METHOD("releaseMemory", "(J)V", release_memory),
    METHOD("cacheBytes", "(J)J", cache_bytes),
    METHOD("setObservedTable", "(JI" STRING ")I", set_observed_table),
    METHOD("takeDirty", "(J)J", take_dirty),
    METHOD("createFunction", "(J" STRING "IZL" TYPE("NativeFunction") ";)I", create_function),
    METHOD("setTrace", "(JL" TYPE("NativeTrace") ";)V", set_trace),
    METHOD("prepare", "(J[BIZ[J)I", prepare),
    METHOD("finalizeStatement", "(J)V", finalize_statement),
    METHOD("step", "(JJ)I", step),
    METHOD("reset", "(JJ)I", reset),
    METHOD("isBusy", "(J)Z", is_busy),
    METHOD("isReadOnly", "(J)Z", is_read_only),
    METHOD("parameterCount", "(J)I", parameter_count),
    METHOD("parameterName", "(JI)" STRING, parameter_name),
    METHOD("bindNull", "(JI)I", bind_null),
    METHOD("bindLong", "(JIJ)I", bind_long),
    METHOD("bindDouble", "(JID)I", bind_double),
    METHOD("bindText", "(JI" STRING ")I", bind_text),
    METHOD("bindBlob", "(JI[B)I", bind_blob),
    METHOD("columnCount", "(J)I", column_count),
    METHOD("columnName", "(JI)" STRING, column_name),
    METHOD("columnType", "(JI)I", column_type),
    METHOD("columnLong", "(JI)J", column_long),
    METHOD("columnDouble", "(JI)D", column_double),
    METHOD("columnText", "(JI)" STRING, column_text),
    METHOD("columnBlob", "(JI)[B", column_blob),
};

// What JNI_OnLoad looks up. Each returns 0 with the exception pending, and the load ends there.

static int find_class(JNIEnv *env, const char *name, jclass *found) { return (*found = (*env)->FindClass(env, name)) != NULL; }

static int keep_class(JNIEnv *env, const char *name, jclass *kept) {
    jclass found;
    return find_class(env, name, &found) && (*kept = (*env)->NewGlobalRef(env, found)) != NULL;
}

static int find_method(JNIEnv *env, jclass type, const char *name, const char *signature, jmethodID *found) {
    return (*found = (*env)->GetMethodID(env, type, name, signature)) != NULL;
}

static int find_static(JNIEnv *env, jclass type, const char *name, const char *signature, jmethodID *found) {
    return (*found = (*env)->GetStaticMethodID(env, type, name, signature)) != NULL;
}

static int find_field(JNIEnv *env, jclass type, const char *name, const char *signature, jfieldID *found) {
    return (*found = (*env)->GetFieldID(env, type, name, signature)) != NULL;
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *loaded, void *reserved) {
    vm = loaded;
    JNIEnv *env = current_env();
    if (env == NULL) return JNI_ERR;
    jclass function, trace, bridge;
    int isFound = keep_class(env, "java/lang/Long", &java.longClass) && keep_class(env, "java/lang/Double", &java.doubleClass) &&
        keep_class(env, "java/lang/String", &java.stringClass) && keep_class(env, "java/lang/Object", &java.objectClass) &&
        keep_class(env, "[B", &java.bytesClass) && keep_class(env, TYPE("NativeFailure"), &java.failureClass) &&
        find_class(env, TYPE("NativeFunction"), &function) && find_class(env, TYPE("NativeTrace"), &trace) &&
        find_class(env, TYPE("SQLiteNative"), &bridge) &&
        find_static(env, java.longClass, "valueOf", "(J)Ljava/lang/Long;", &java.longValueOf) &&
        find_method(env, java.longClass, "longValue", "()J", &java.longValue) &&
        find_static(env, java.doubleClass, "valueOf", "(D)Ljava/lang/Double;", &java.doubleValueOf) &&
        find_method(env, java.doubleClass, "doubleValue", "()D", &java.doubleValue) &&
        find_field(env, java.failureClass, "code", "I", &java.failureCode) &&
        find_field(env, java.failureClass, "message", STRING, &java.failureMessage) &&
        find_method(env, function, "call", "([Ljava/lang/Object;)Ljava/lang/Object;", &java.functionCall) &&
        find_method(env, trace, "statement", "(" STRING STRING ")V", &java.traceStatement);
    if (!isFound) return JNI_ERR;
    if ((*env)->RegisterNatives(env, bridge, methods, sizeof methods / sizeof *methods) != 0) return JNI_ERR;
    return JNI_VERSION_1_6;
}
