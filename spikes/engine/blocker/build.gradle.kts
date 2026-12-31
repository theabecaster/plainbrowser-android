plugins { alias(libs.plugins.android.library) }

// The app's own blocker, not a copy: its Kotlin, and what engine/content-blocking/rust/build.sh put into build/blocker.
android {
    namespace = "com.plainbrowser.engine.contentblocking"
    sourceSets.getByName("main") {
        kotlin.directories += listOf("../../../engine/content-blocking/src/main/kotlin", "../../../core/signposts/src/main/kotlin", "../../../core/browser-core/src/main/kotlin")
        jniLibs.directories += "../../../build/blocker/jniLibs"
        assets.directories += "../../../build/blocker/assets"
    }
}

// One file of :core:browser-core asks for it, and nothing here uses that file. The version is the one that the engines' libraries bring, so the
// spike's apps stay as they were measured.
dependencies { compileOnly("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0") }

// -Pspike.blocker=off: for the probes that load no blocker. The apps are built without its library and engine files, and its probe fails in them.
if (providers.gradleProperty("spike.blocker").orNull != "off") tasks.named("preBuild") {
    val root = rootDir.resolve("../..").canonicalFile
    val checked = providers.exec {
        commandLine("python3", "-B", root.resolve("tools/blocklists/identity.py"), "check", root.resolve("build/blocker"))
        isIgnoreExitValue = true
    }
    val exit = checked.result.map { it.exitValue }
    val fault = checked.standardError.asText
    doFirst { check(exit.get() == 0) { fault.get() } }
}
