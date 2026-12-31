package com.plainbrowser.platform.android

import com.plainbrowser.core.signposts.SignpostSink

// The twin of src/debug's file. Release, benchmark and traffic builds have this one: no StrictMode, no guard, no checks.

/** Nothing: a measured build must be the one we ship, and a phone maker's own code may break the rule. */
fun installDebugGuards() = Unit

internal fun checked(sink: SignpostSink) = sink
