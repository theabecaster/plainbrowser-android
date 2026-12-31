import com.android.build.api.dsl.CommonExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.artifacts.dsl.LockMode
import org.gradle.api.tasks.testing.Test
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

/** The Android levels (docs/plan/01, 2.1). */
object PlainSdk {
    const val COMPILE = 37
    const val COMPILE_MINOR = 2
    const val TARGET = 37
    const val MIN = 35
}

/** `:engine:web-webview` is `com.plainbrowser.engine.webwebview`. */
internal fun plainNamespace(module: String) = "com.plainbrowser" + module.replace(':', '.').replace("-", "")

internal val Project.catalog get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

/** What every module has: locked dependencies, `licenseCheck`, `checkLayers` and `plainLint`. */
internal fun Project.plainModule(testOnly: Boolean = false) {
    dependencyLocking.lockMode.set(LockMode.STRICT)
    // An empty artifact since Kotlin 2.0. Gradle writes no lock for it and then misses it (Firebase's graph, 9.8.1).
    dependencyLocking.ignoredDependencies.add("org.jetbrains.kotlin:kotlin-stdlib-common")
    configurations.configureEach {
        if (isChecked(name)) resolutionStrategy.activateDependencyLocking()
    }
    registerLicenseCheck(testOnly)
    registerLayerCheck()
    val kotlin = tasks.withType<KotlinJvmCompile>()
    // Tests too, and code of the release build alone: only so is a wrong caller of a client always seen.
    tasks.register("compileAll") {
        group = "verification"
        description = "Compiles every source set of this module."
        dependsOn(kotlin)
    }
    tasks.register("plainLint") {
        group = "verification"
        description = "Every lint of this module (scripts/check.sh --lint)."
        dependsOn("licenseCheck", "checkLayers", "compileAll")
    }
}

internal fun Project.plainKotlin() {
    tasks.withType<KotlinJvmCompile>().configureEach { compilerOptions.jvmTarget.set(JvmTarget.JVM_17) }
    tasks.withType<KotlinJvmCompile>().configureEach { compilerOptions.optIn.addAll(httpClientOptIns(name)) }
}

internal fun Project.plainAndroid(android: CommonExtension) {
    plainKotlin()
    android.apply {
        namespace = plainNamespace(path)
        compileSdk { version = release(PlainSdk.COMPILE) { minorApiLevel = PlainSdk.COMPILE_MINOR } }
        defaultConfig.minSdk = PlainSdk.MIN
        compileOptions.sourceCompatibility = JavaVersion.VERSION_17
        compileOptions.targetCompatibility = JavaVersion.VERSION_17
        lint.error += "ObsoleteSdkInt" // a version check at or below minSdk
    }
}
