import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.component.ProjectComponentIdentifier

plugins { alias(libs.plugins.android.application) }

// The one flavor keeps the names that the drivers and the older records use.
android {
    namespace = "com.plainbrowser.spike.engine"
    defaultConfig {
        applicationId = "com.plainbrowser.spike.engine"
        targetSdk = 37
        versionCode = 1
        versionName = "7.0"
        ndk { abiFilters += "arm64-v8a" }
    }
    // Mapped out of the installed app instead of unpacked at each start (engine/content-blocking, EngineFiles.kt).
    androidResources { noCompress += "engine" }
    flavorDimensions += "engine"
    productFlavors {
        create("webview") { applicationIdSuffix = ".webview" }
    }
    buildTypes {
        // What sizes and times are taken from: shrunk, not debuggable, signed with the machine's debug key.
        create("measure") {
            initWith(getByName("release"))
            isMinifyEnabled = true
            isShrinkResources = true
            isProfileable = true
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
}

androidComponents { beforeVariants(selector().withBuildType("release")) { it.enable = false } }

dependencies {
    implementation(project(":seam"))
    "webviewImplementation"(project(":webview"))
}

/** The spike links only what the repository's table allows, and nothing closed from Google. */
tasks.register("checkLibraries") {
    val table = rootDir.resolve("../../gradle/dependency-table.tsv")
    inputs.file(table)
    val root = configurations.getByName("webviewMeasureRuntimeClasspath").incoming.resolutionResult.rootComponent
    doLast {
        val allowed = table.readLines().filter { it.startsWith("allow\t") }.map { it.split("\t")[1] }
        val libraries = sortedSetOf<String>()       // everything that comes along
        val named = sortedSetOf<String>()           // what the spike's own modules ask for
        val seen = hashSetOf<Any>()
        fun walk(component: ResolvedComponentResult) {
            if (!seen.add(component.id)) return
            (component.id as? ModuleComponentIdentifier)?.let { libraries += "${it.group}:${it.module}:${it.version}" }
            for (next in component.dependencies.filterIsInstance<ResolvedDependencyResult>().map { it.selected }) {
                val id = next.id
                if (component.id is ProjectComponentIdentifier && id is ModuleComponentIdentifier) named += "${id.group}:${id.module}"
                walk(next)
            }
        }
        walk(root.get())
        named -= "org.jetbrains.kotlin:kotlin-stdlib"
        println("The spike links ${named.joinToString()}, and with them ${libraries.size} libraries: ${libraries.joinToString()}")
        check(named.any { "webkit" in it }) { "androidx.webkit is not among the libraries read" }
        val wrong = (named - allowed.toSet()).map { "$it has no 'allow' row in gradle/dependency-table.tsv" } +
            libraries.filter { it.startsWith("com.google.android.gms:") || it.startsWith("com.google.firebase:") }.map { "the closed library $it comes along" }
        check(wrong.isEmpty()) { wrong.joinToString("\n") }
    }
}
