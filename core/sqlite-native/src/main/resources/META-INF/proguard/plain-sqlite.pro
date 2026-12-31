# plain_sqlite.c finds these by name when the library is loaded (JNI_OnLoad), all of them or none. R8 reads this file from the module's jar.
-keep class com.plainbrowser.core.sqlitenative.SQLiteNative { native <methods>; }
-keep class com.plainbrowser.core.sqlitenative.NativeFailure { int code; java.lang.String message; }
-keep class com.plainbrowser.core.sqlitenative.NativeFunction { java.lang.Object call(java.lang.Object[]); }
-keep class com.plainbrowser.core.sqlitenative.NativeTrace { void statement(java.lang.String, java.lang.String); }
