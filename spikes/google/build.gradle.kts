import com.android.build.api.artifact.SingleArtifact
import java.util.zip.ZipFile

plugins {
    id("plain.module") apply false      // brings the rules of build-logic
    alias(libs.plugins.kotlin.jvm) apply false      // also sets the version of Android's built-in Kotlin
    alias(libs.plugins.android.application)
}

/** Each library alone, so that what it brings is its own. `bare` has none: everything else is held against it. */
val libraries: Map<String, List<Any>> = mapOf(
    "bare" to emptyList(),
    "barcode" to listOf(libs.mlkit.barcode),
    "text" to listOf(libs.mlkit.textRecognition),
    "translate" to listOf(libs.mlkit.translate),
    "language" to listOf(libs.mlkit.languageId),
    "prompt" to listOf(libs.mlkit.genaiPrompt),
    "summary" to listOf(libs.mlkit.genaiSummarization),
    "messaging" to listOf(libs.firebase.messaging),
    "cast" to listOf(libs.cast.framework, libs.androidx.mediarouter),
    "credentials" to listOf(libs.androidx.credentials),
    "account" to listOf(libs.androidx.credentials, libs.androidx.credentials.playServicesAuth, libs.googleid),
    "blockstore" to listOf(libs.blockstore),
    "referrer" to listOf(libs.installreferrer),
)
val mlkit = listOf("barcode", "text", "translate", "prompt", "summary")      // not "language": it reports about every page (plan 02, 7.22a)

/** The compositions of plan 01, 2.4, without Plain's own code. */
val together = mapOf(
    "browserMlkit" to mlkit,
    "fullPlain" to listOf("messaging", "account", "blockstore"),
    "fullMlkit" to mlkit + listOf("messaging", "account", "blockstore"),
    "everything" to mlkit + listOf("messaging", "account", "blockstore", "cast"),
)

/** The builds that call the libraries: ML Kit beside its own versions, and beside those that Firebase Messaging lifts; the account's calls. */
val runs = mapOf("runBrowser" to "browserMlkit", "runFull" to "fullMlkit", "runAccount" to "fullPlain", "runStart" to "fullMlkit")

android {
    namespace = "com.plainbrowser.spike.google"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "com.plainbrowser.spike.google"
        minSdk = 35
        targetSdk = 37
        versionCode = 1
        versionName = "SP-6"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    flavorDimensions += "library"
    productFlavors {
        (libraries.keys + together.keys + runs.keys).forEach { create(it) { dimension = "library" } }
        named("runStart") { applicationIdSuffix = ".start" }
    }
    runs.keys.forEach { run ->
        sourceSets.named(run) {
            val sources = when (run) { "runAccount" -> listOf("signin", "run"); "runStart" -> listOf("start"); else -> listOf("run", "mlkit") }
            manifest.srcFile("src/${sources.first()}/AndroidManifest.xml")
            sources.forEach { kotlin.directories.add("src/$it/kotlin") }
        }
    }
    buildTypes {
        // Shrunk, so that a size is what the library's own keep rules hold on to: the least it costs before anybody calls it.
        create("measure") {
            initWith(getByName("release"))
            isMinifyEnabled = true
            isShrinkResources = true
            isProfileable = true
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "keep.pro")
        }
    }
}

dependencies {
    fun add(flavor: String, names: List<String>) = names.flatMap { libraries.getValue(it) }.forEach { add("${flavor}Implementation", it) }
    libraries.keys.forEach { add(it, listOf(it)) }
    together.forEach { (flavor, names) -> add(flavor, names) }
    runs.forEach { (run, composition) ->
        add(run, together.getValue(composition) + if (run == "runBrowser" || run == "runFull") listOf("language") else emptyList())
        listOf(libs.okhttp, libs.coroutines.core, libs.coroutines.android, libs.zxing.core).forEach { add("${run}Implementation", it) }
        add("${run}Implementation", "org.jetbrains.kotlinx:kotlinx-coroutines-guava:${libs.versions.coroutines.get()}")
    }
    listOf("runFull", "runAccount", "runStart", "messaging", "fullPlain", "fullMlkit", "everything").forEach { add("${it}Implementation", platform(libs.firebase.bom)) }
}

val tables = rootDir.resolve("../../gradle")
val rules = CompositionRules(tables.resolve("modules.tsv").readText(), tables.resolve("dependency-table.tsv").readText(), tables.resolve("licenses.tsv").readText())

val graphs = tasks.register("graphs") { description = "Writes what each library brings to build/graphs." }

androidComponents {
    beforeVariants { it.enable = it.buildType == "measure" }
    onVariants { variant ->
        val flavor = variant.flavorName!!
        if (flavor in runs) return@onVariants
        val root = variant.runtimeConfiguration.incoming.resolutionResult.rootComponent
        val artifacts = variant.runtimeConfiguration.incoming.artifacts
        val manifest = variant.artifacts.get(SingleArtifact.MERGED_MANIFEST)
        val apk = variant.artifacts.get(SingleArtifact.APK)
        val folder = layout.buildDirectory.dir("graphs/$flavor")
        val task = tasks.register("graph${flavor.replaceFirstChar(Char::uppercase)}") {
            inputs.files(artifacts.artifactFiles)
            inputs.files(manifest, apk)
            outputs.dir(folder)
            doLast {
                val to = folder.get().asFile.apply { deleteRecursively(); mkdirs() }
                val seen = linkedMapOf<String, MutableSet<String>>()
                fun walk(component: ResolvedComponentResult) {
                    for (edge in component.dependencies) {
                        if (edge !is ResolvedDependencyResult || edge.isConstraint) continue
                        val isNew = edge.selected.id.displayName !in seen
                        seen.getOrPut(edge.selected.id.displayName) { sortedSetOf() } += component.id.displayName
                        if (isNew) walk(edge.selected)
                    }
                }
                walk(root.get())
                to.resolve("graph.tsv").writeText(seen.entries.sortedBy { it.key }.joinToString("") { "${it.key}\t${it.value.joinToString(",")}\n" })
                to.resolve("files.tsv").writeText(artifacts.artifacts.sortedBy { it.id.componentIdentifier.displayName }.joinToString("") { "${it.id.componentIdentifier.displayName}\t${it.file}\n" })
                val closed = seen.keys.map { it.substringBeforeLast(':') }.filter(rules::isClosed)
                val natives = apk.get().asFile.walk().single { it.extension == "apk" }.let { file ->
                    ZipFile(file).use { zip -> zip.entries().toList().map { it.name }.filter { it.startsWith("lib/") }.map { "native:" + it.substringAfterLast('/') } }
                }
                to.resolve("list.txt").writeText((closed + natives).distinct().sorted().joinToString("") { "$it\n" })
                val named = artifacts.artifacts.flatMap { artifact ->
                    val owner = artifact.id.componentIdentifier.displayName.substringBeforeLast(':')
                    if (rules.isClosed(owner)) hostsIn(artifact.file).map { "$owner $it" } else emptyList()
                }
                to.resolve("hosts.txt").writeText(named.distinct().sorted().joinToString("") { "$it\n" })
                manifest.get().asFile.copyTo(to.resolve("AndroidManifest.xml"))
                apk.get().asFile.walk().single { it.extension == "apk" }.copyTo(to.resolve("app.apk"))
            }
        }
        graphs.configure { dependsOn(task) }
    }
}
