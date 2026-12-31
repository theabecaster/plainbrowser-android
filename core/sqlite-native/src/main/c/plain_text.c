#include "plain_text.h"

#include <stdint.h>
#include <string.h>

#include "sqlite3.h"

enum { SMALL_CHARS = 512 };

/// Whether every byte is ASCII and none is NUL: then the modified UTF-8 of JNI is the same as UTF-8.
static int is_plain_ascii(const unsigned char *bytes, size_t count) {
    unsigned char seen = 0;
    int hasNul = 0;
    for (size_t i = 0; i < count; i++) {
        seen |= bytes[i];
        hasNul |= bytes[i] == 0;
    }
    return seen < 0x80 && !hasNul;
}

/// Writes at most `count` UTF-16 units, since no UTF-8 sequence is shorter than its UTF-16.
static size_t to_utf16(const unsigned char *bytes, size_t count, jchar *out) {
    size_t written = 0;
    size_t i = 0;
    while (i < count) {
        unsigned char lead = bytes[i++];
        if (lead < 0x80) {
            out[written++] = lead;
            continue;
        }
        uint32_t scalar;
        int missing;
        // The range of the second byte shuts out overlong forms, surrogates and what lies past U+10FFFF.
        unsigned char low = 0x80, high = 0xBF;
        if (lead >= 0xC2 && lead <= 0xDF) {
            missing = 1;
            scalar = lead & 0x1F;
        } else if (lead >= 0xE0 && lead <= 0xEF) {
            missing = 2;
            scalar = lead & 0x0F;
            if (lead == 0xE0) low = 0xA0;
            if (lead == 0xED) high = 0x9F;
        } else if (lead >= 0xF0 && lead <= 0xF4) {
            missing = 3;
            scalar = lead & 0x07;
            if (lead == 0xF0) low = 0x90;
            if (lead == 0xF4) high = 0x8F;
        } else {
            out[written++] = 0xFFFD;
            continue;
        }
        while (missing > 0 && i < count && bytes[i] >= low && bytes[i] <= high) {
            scalar = scalar << 6 | (bytes[i++] & 0x3F);
            low = 0x80;
            high = 0xBF;
            missing--;
        }
        if (missing > 0) {
            out[written++] = 0xFFFD;
        } else if (scalar < 0x10000) {
            out[written++] = (jchar)scalar;
        } else {
            scalar -= 0x10000;
            out[written++] = (jchar)(0xD800 | scalar >> 10);
            out[written++] = (jchar)(0xDC00 | (scalar & 0x3FF));
        }
    }
    return written;
}

void plain_throw_out_of_memory(JNIEnv *env) {
    jclass type = (*env)->FindClass(env, "java/lang/OutOfMemoryError");
    if (type != NULL) (*env)->ThrowNew(env, type, "text of a database");
}

jstring plain_string(JNIEnv *env, const unsigned char *bytes, size_t count) {
    if (is_plain_ascii(bytes, count)) return (*env)->NewStringUTF(env, (const char *)bytes);
    jchar small[SMALL_CHARS];
    jchar *chars = small;
    if (count > SMALL_CHARS) {
        chars = sqlite3_malloc64(count * sizeof(jchar));
        if (chars == NULL) {
            plain_throw_out_of_memory(env);
            return NULL;
        }
    }
    jstring string = (*env)->NewString(env, chars, (jsize)to_utf16(bytes, count, chars));
    if (chars != small) sqlite3_free(chars);
    return string;
}

static int is_high(jchar unit) { return (unit & 0xFC00) == 0xD800; }
static int is_low(jchar unit) { return (unit & 0xFC00) == 0xDC00; }

static size_t to_utf8(const jchar *chars, size_t count, char *out) {
    unsigned char *next = (unsigned char *)out;
    for (size_t i = 0; i < count; i++) {
        uint32_t scalar = chars[i];
        if (scalar < 0x80) {
            *next++ = (unsigned char)scalar;
            continue;
        }
        if (is_high(chars[i]) && i + 1 < count && is_low(chars[i + 1])) {
            scalar = 0x10000 + ((scalar & 0x3FF) << 10 | (chars[++i] & 0x3FF));
            *next++ = (unsigned char)(0xF0 | scalar >> 18);
            *next++ = (unsigned char)(0x80 | (scalar >> 12 & 0x3F));
            *next++ = (unsigned char)(0x80 | (scalar >> 6 & 0x3F));
            *next++ = (unsigned char)(0x80 | (scalar & 0x3F));
            continue;
        }
        if (is_high(chars[i]) || is_low(chars[i])) scalar = 0xFFFD;
        if (scalar < 0x800) {
            *next++ = (unsigned char)(0xC0 | scalar >> 6);
        } else {
            *next++ = (unsigned char)(0xE0 | scalar >> 12);
            *next++ = (unsigned char)(0x80 | (scalar >> 6 & 0x3F));
        }
        *next++ = (unsigned char)(0x80 | (scalar & 0x3F));
    }
    return (size_t)(next - (unsigned char *)out);
}

int plain_text_init(JNIEnv *env, PlainText *text, jstring string) {
    text->bytes = text->small;
    text->count = 0;
    size_t length = (size_t)(*env)->GetStringLength(env, string);
    jchar small[SMALL_CHARS];
    jchar *chars = small;
    if (length > SMALL_CHARS) {
        chars = sqlite3_malloc64(length * sizeof(jchar));
        if (chars == NULL) return 0;
    }
    (*env)->GetStringRegion(env, string, 0, (jsize)length, chars);
    // A UTF-16 unit takes at most three bytes; a pair takes four.
    if (length * 3 + 1 > sizeof text->small) {
        text->bytes = sqlite3_malloc64(length * 3 + 1);
        if (text->bytes == NULL) {
            if (chars != small) sqlite3_free(chars);
            return 0;
        }
    }
    text->count = to_utf8(chars, length, text->bytes);
    text->bytes[text->count] = 0;
    if (chars != small) sqlite3_free(chars);
    return 1;
}

int plain_text_is_allocated(const PlainText *text) { return text->bytes != text->small; }

void plain_text_free(PlainText *text) {
    if (plain_text_is_allocated(text)) sqlite3_free(text->bytes);
}
