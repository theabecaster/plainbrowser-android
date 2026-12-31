package com.plainbrowser.uitests

/** A test of the shrunk `benchmark` build (`-Pplain.uitests=benchmark`). It is left out of a run on `debug`, and the others out of its own. */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS)
annotation class Measured
