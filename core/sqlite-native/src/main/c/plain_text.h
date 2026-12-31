// Text between SQLite (UTF-8) and the JVM (UTF-16). JNI's own "UTF" calls use a modified UTF-8 that writes U+0000 and
// everything above U+FFFF in another way, so they are used for plain ASCII only.

#ifndef PLAIN_TEXT_H
#define PLAIN_TEXT_H

#include <jni.h>
#include <stddef.h>

/// The string of `count` bytes, which a NUL must follow. A broken sequence becomes U+FFFD, one for each longest broken
/// part, as Swift's `String(decoding:as:)` and Java's decoder do. NULL with a Java exception pending when memory is short.
jstring plain_string(JNIEnv *env, const unsigned char *bytes, size_t count);

void plain_throw_out_of_memory(JNIEnv *env);

/// UTF-8 for one string. Short text stays in `small`; longer text is allocated with sqlite3_malloc64.
typedef struct {
    char *bytes;
    size_t count;
    char small[512];
} PlainText;

/// Fills `text`, with a NUL after the last byte. A lone surrogate becomes U+FFFD. Returns 0 when memory is short.
int plain_text_init(JNIEnv *env, PlainText *text, jstring string);
int plain_text_is_allocated(const PlainText *text);
void plain_text_free(PlainText *text);

#endif
