import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.TestExtension
import com.android.build.api.dsl.VariantDimension
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import com.android.build.api.variant.BuildConfigField
import com.android.build.api.variant.TestAndroidComponentsExtension
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate
import javax.inject.Inject

private const val DEV_HOST = "api.dev.plainbrowser.com"
private const val PROD_HOST = "api.plainbrowser.com"

/** Its name for the phone and for its own About. */
private fun VariantDimension.isCalled(name: String) {
    manifestPlaceholders["appLabel"] = name
    buildConfigField("String", "APP_NAME", "\"$name\"")
}

/**
 * What a build of each `env` is. The link scheme comes from here alone, never from the build type (FE-064). The id is the app's name for Android and
 * the store alone: classes keep the package `com.plainbrowser.app` in every build.
 */
private enum class Env(val label: String, val scheme: String, val id: String) {
    DEV("Plain Dev", "plainbrowser.dev", "com.plainbrowser.app.dev"),
    PROD("Plain", "plainbrowser", "com.plainbrowser.android");

    val key = name.lowercase()
}

private val editions = listOf("full", "browser")

/**
 * What people look at until there is a Dev key: the code of a release, signed with this machine's debug key and with an id of its own, so that it stands beside
 * Plain Dev and no test script meets it. Never for release.
 */
internal const val PREVIEW = "preview"

/** Nobody builds the measured types against production: they run on emulators and beside Plain Dev (docs/plan/01, 2.4). */
private fun isBuilt(env: String?, buildType: String?, edition: String? = null) =
    if (buildType == PREVIEW) env == Env.DEV.key && edition == "browser" else env == Env.DEV.key || buildType in setOf("debug", "release")

/** The Dev key, from the environment (scripts/local.env names it on the one Mac that has it), or null. */
private class DevKey(val store: File, val alias: String, val password: String, val print: String) {
    companion object {
        fun of(value: (String) -> String?): DevKey? {
            fun set(name: String) = value(name)?.takeIf { it.isNotBlank() }
            val store = set("PLAIN_DEV_KEYSTORE")?.let(::File)?.takeIf { it.isFile } ?: return null
            return DevKey(
                store, set("PLAIN_DEV_KEY_ALIAS") ?: return null, set("PLAIN_DEV_KEY_PASSWORD") ?: return null,
                set("PLAIN_DEV_CERT_SHA256")?.replace(":", "")?.lowercase() ?: return null,
            )
        }
    }
}

/** Flavors, build types, switches and signing of `:app` (docs/plan/01, 2.4). */
internal fun Project.plainApp(android: ApplicationExtension, components: ApplicationAndroidComponentsExtension) {
    val switches = Switches.of(this)
    val devKey = DevKey.of { providers.environmentVariable(it).orNull }
    // Both win over what this file says, and nothing in the finished app would tell.
    providers.gradlePropertiesPrefixedBy("android.injected.signing.").get().keys.firstOrNull()
        ?.let { throw GradleException("Signing comes from the build alone: take $it away") }
    providers.gradleProperty("android.enableR8.fullMode").orNull?.takeIf { it != "true" }
        ?.let { throw GradleException("R8 runs in full mode: take android.enableR8.fullMode=$it away") }

    android.apply {
        buildFeatures.buildConfig = true
        // 42 KB that nobody reads (TestCode.kt), and what Android's tools leave out by themselves as long as nobody names a pattern.
        androidResources.ignoreAssetsPatterns += "!$SUFFIX_LIST:!.svn:!.git:!.ds_store:!*.scc:.*:<dir>_*:!CVS:!thumbs.db:!picasa.ini:!*~".split(':')
        defaultConfig.targetSdk = PlainSdk.TARGET
        defaultConfig.versionName = providers.gradleProperty("plain.versionName").get()
        defaultConfig.versionCode = providers.gradleProperty("plain.versionCode").get().toInt()
        val dev = devKey?.let { key ->
            signingConfigs.create("dev") {
                storeFile = key.store
                storePassword = key.password
                keyAlias = key.alias
                keyPassword = key.password
            }
        }
        flavorDimensions += listOf("env", "edition")
        for (env in Env.entries) productFlavors.create(env.key) {
            dimension = "env"
            applicationId = env.id
            isCalled(env.label)
            manifestPlaceholders["linkScheme"] = env.scheme
            buildConfigField("String", "LINK_SCHEME", "\"${env.scheme}\"")
            // A build type's own key wins over this one, so it signs release (and benchmark for the phone) alone.
            if (env == Env.DEV) signingConfig = dev
        }
        for (edition in editions) productFlavors.create(edition) { dimension = "edition" }
        val release = buildTypes.getByName("release") { optimization.enable = true }
        for (name in listOf("benchmark", "traffic")) buildTypes.create(name) {
            initWith(release)
            matchingFallbacks += "release"
            isProfileable = true
            // What a profile is recorded on: R8 looks for the names of the source in it and writes its own.
            if (name == "benchmark" && switches.profile) optimization.enable = false
            // Beside Plain Dev, so that proving the traffic session on it touches nobody's tabs.
            if (name == "traffic" && switches.trafficFixture) applicationIdSuffix = ".traffic"
            signingConfig = if (name == "benchmark" && switches.phone) null else signingConfigs.getByName("debug")
        }
        buildTypes.create(PREVIEW) {
            initWith(release)
            matchingFallbacks += "release"
            applicationIdSuffix = ".$PREVIEW"
            versionNameSuffix = "-$PREVIEW-not-for-release"
            isCalled("Plain Preview")
            signingConfig = signingConfigs.getByName("debug")
        }
        // Every phone with Android 15 that we support is arm64; the emulators of a Linux machine are not. A library may bring more, and a phone
        // that installs by one of those folders would miss SQLite.
        for (type in buildTypes) type.ndk.abiFilters += if (type.name == "debug") listOf("arm64-v8a", "x86_64") else listOf("arm64-v8a")
    }

    fun use(module: String, configuration: String = "implementation") = dependencies.add(configuration, dependencyFactory.createProjectDependency(module))
    if (switches.mlkit) listOf(":google:mlkit", ":engine:intelligence-report").forEach { use(it) }
    if (switches.cast) use(":google:cast")
    if (switches.referrerSpike) use(":google:referrer", "browserImplementation")

    val verifyAll = tasks.register("verifyComposition") {
        group = "verification"
        description = "verifyComposition for every release, benchmark and traffic build."
    }
    val verifyManifests = tasks.register("verifyManifest") {
        group = "verification"
        description = "Holds the merged manifest of every build against gradle/manifest.tsv."
    }
    tasks.named("plainLint") { dependsOn(verifyManifests) }
    tasks.register("nativeTrafficCheck") {
        group = "verification"
        description = "nativeTrafficCheck for both editions as they ship: which requests Plain's own code can make (docs/plan/01, 2.4)."
    }
    components.beforeVariants { it.enable = it.productFlavors.toMap().let { flavors -> isBuilt(flavors["env"], it.buildType, flavors["edition"]) } }
    components.onVariants { variant ->
        val flavors = variant.productFlavors.toMap()
        val name = variant.name.replaceFirstChar { it.uppercase() }
        val debug = variant.buildType == "debug"
        // Only what ships reaches the people's server. Every other build, one that nobody has thought of yet too, reaches the dev server.
        val host = if (flavors["env"] == Env.PROD.key && variant.buildType == "release") PROD_HOST else DEV_HOST
        variant.buildConfigFields!!.put("SERVER_HOST", BuildConfigField("String", "\"$host\"", null))
        variant.buildConfigFields!!.put("HAS_BLOCKER", BuildConfigField("boolean", "${!isWithoutBlocker()}", null))

        // The file goes into the assets, so no APK and no bundle is made before the check has passed.
        val verify = registerVerifyComposition(
            "verifyComposition$name", flavors.getValue("edition"), enforced = !debug, variant.runtimeConfiguration,
            variant.artifacts.get(SingleArtifact.MERGED_MANIFEST), variant.artifacts.get(SingleArtifact.MERGED_NATIVE_LIBS),
        )
        variant.sources.assets!!.addGeneratedSourceDirectory(verify, VerifyComposition::output)
        if (!debug) verifyAll.configure { dependsOn(verify) }
        val root = rootProject.layout.projectDirectory
        val verifyManifest = tasks.register("verifyManifest$name", VerifyManifest::class.java) {
            build.set(variant.name)
            manifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
            table.set(root.file("gradle/manifest.tsv"))
            papersOf(root.asFile)?.let { roadmap.set(it.resolve("docs/plan/06-delivery-roadmap.md")) }
            leaving.set(layout.projectDirectory.file("src/main/res/xml/nothing_leaves.xml"))
        }
        verifyManifests.configure { dependsOn(verifyManifest) }
        testCode(variant, switches)
        holdsBlocker(variant, name)
        if (flavors["env"] == Env.PROD.key && variant.buildType == "release") nativeTraffic(variant, flavors.getValue("edition"), switches, host)

        val needsDevKey = flavors["env"] == Env.DEV.key && (variant.buildType == "release" || (variant.buildType == "benchmark" && switches.phone))
        if (needsDevKey) {
            val key = tasks.register("requireDevKey$name", RequireDevKey::class.java) {
                build.set(variant.name)
            }
            val signed = tasks.register("verifySigning$name", VerifySigning::class.java) {
                build.set(variant.name)
                print.set(devKey?.print.orEmpty())
                apks.from(variant.artifacts.get(SingleArtifact.APK))
                signer.set(components.sdkComponents.sdkDirectory.map { it.file("build-tools/${android.buildToolsVersion}/apksigner") })
            }
            tasks.configureEach {
                if (this.name == "package$name") {
                    dependsOn(key)
                    finalizedBy(signed)
                }
            }
        }
        if (flavors["env"] != Env.PROD.key || variant.buildType != "release") {
            val refused = tasks.register("refuseBundle$name", RefuseBundle::class.java) { build.set(variant.name) }
            tasks.configureEach { if (this.name == "build${name}PreBundle" || this.name == "package${name}Bundle") dependsOn(refused) }
        }
    }
}

/** Without this a build that needs the Dev key would come out unsigned, or with another key, and nobody would be told. */
abstract class RequireDevKey : DefaultTask() {
    @get:Input abstract val build: Property<String>

    /** The environment is read here, so that no password is written into Gradle's records of a task's inputs. */
    @TaskAction fun check() {
        val key = DevKey.of(System::getenv) ?: throw GradleException(
            "${build.get()} is signed with the Dev key, and this machine has none. Set PLAIN_DEV_KEYSTORE (the file), " +
                "PLAIN_DEV_KEY_ALIAS, PLAIN_DEV_KEY_PASSWORD and PLAIN_DEV_CERT_SHA256 (its certificate's fingerprint); " +
                "only the maintainer has the key. For an emulator, build debug, traffic or benchmark.",
        )
        val certificate = KeyStore.getInstance(key.store, key.password.toCharArray()).getCertificate(key.alias) as? X509Certificate
            ?: throw GradleException("PLAIN_DEV_KEYSTORE has no key named PLAIN_DEV_KEY_ALIAS")
        if ("CN=Android Debug" in certificate.subjectX500Principal.name) {
            throw GradleException("${build.get()} is signed with the Dev key, and PLAIN_DEV_KEYSTORE is a debug key")
        }
        val print = MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString("") { "%02x".format(it) }
        if (print != key.print) throw GradleException("PLAIN_DEV_KEYSTORE signs with $print, not with the Dev key that PLAIN_DEV_CERT_SHA256 names")
    }
}

/** Nobody installs a bundle but Play, and only an APK's signature is checked here. */
abstract class RefuseBundle : DefaultTask() {
    @get:Input abstract val build: Property<String>

    @TaskAction fun check() {
        throw GradleException("${build.get()} makes no bundle: bundles are for the store, which gets prodFullRelease or prodBrowserRelease")
    }
}

/** Looks at the finished APK, whatever the build files said about signing, and prints its fingerprint. */
abstract class VerifySigning : DefaultTask() {
    @get:Input abstract val build: Property<String>
    @get:Input abstract val print: Property<String>
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val apks: ConfigurableFileCollection
    @get:Internal abstract val signer: RegularFileProperty
    @get:Inject abstract val exec: ExecOperations

    @TaskAction fun check() {
        val found = apks.asFileTree.files.filter { it.extension == "apk" }
        if (found.isEmpty()) return // the packaging failed, and says why
        for (apk in found) {
            val output = ByteArrayOutputStream()
            exec.exec {
                commandLine(signer.get().asFile.path, "verify", "--print-certs", apk.path)
                standardOutput = output
                isIgnoreExitValue = true
            }
            val prints = Regex("""certificate SHA-256 digest: ([0-9a-f]{64})""").findAll(output.toString()).map { it.groupValues[1] }.toSet()
            if (prints != setOf(print.get())) {
                throw GradleException("${build.get()} is signed with ${prints.joinToString().ifEmpty { "nothing" }}, not with the Dev key")
            }
        }
        logger.lifecycle("${build.get()} is signed with ${print.get()}")
    }
}

/**
 * The same flavors for a module that tests `:app`. `:uitests` runs on debug, or with `-Pplain.uitests=benchmark` or `traffic` on that build;
 * the measuring ones run on benchmark.
 */
internal fun Project.plainAppTest(android: TestExtension, components: TestAndroidComponentsExtension) {
    val ui = path == ":uitests"
    val type = if (ui) providers.gradleProperty("plain.uitests").getOrElse("debug") else "benchmark"
    if (type !in setOf("debug", "benchmark", "traffic")) throw GradleException("-Pplain.uitests is debug, benchmark or traffic, not $type")
    android.apply {
        targetProjectPath = ":app"
        flavorDimensions += listOf("env", "edition")
        for (env in Env.entries) productFlavors.create(env.key) {
            dimension = "env"
            buildConfigField("String", "TESTED_APP", "\"${env.id}\"")
            manifestPlaceholders["testedApp"] = env.id
        }
        for (edition in editions) productFlavors.create(edition) { dimension = "edition" }
        // The tests run in a process of their own: the app may be shrunk while they are not, and a test outlives an app it ends.
        experimentalProperties["android.experimental.self-instrumenting"] = true
        buildFeatures.buildConfig = true
        defaultConfig.testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        if (ui) {
            defaultConfig.testInstrumentationRunnerArguments[if (type == "debug") "notAnnotation" else "annotation"] = "com.plainbrowser.uitests.Measured"
        }
        if (type != "debug") buildTypes.create(type) {
            isDebuggable = true // the test APK, not the app it measures
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }
    components.beforeVariants { it.enable = it.buildType == type && isBuilt(it.productFlavors.toMap()["env"], type) }
}
