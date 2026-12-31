import javax.xml.parsers.DocumentBuilderFactory

plugins { alias(libs.plugins.kotlin.jvm) }

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17; allWarningsAsErrors = true } }

dependencies {
    implementation(libs.bouncycastle)
    testImplementation(libs.serialization.json)
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platformLauncher)
    // The fallback of the plan, only to see what it can do. The code under test never uses it.
    testImplementation(libs.conscrypt.openjdk)
}

val repo = layout.projectDirectory.dir("../..")

fun Test.common() {
    useJUnitPlatform()
    systemProperty("sp2.repo", repo.asFile.canonicalPath)
    inputs.dir(repo.dir("contract/vectors/messages"))
    inputs.dir(repo.dir("contract/messages-fixtures"))
    maxParallelForks = 2
}

tasks.test {
    common()
    // The files that Kotlin wrote for the pinned Swift are checked too.
    inputs.files(fileTree(repo.dir("contract-android")))
    testLogging { events("failed", "skipped") }
    addTestListener(object : TestListener {
        override fun beforeSuite(suite: TestDescriptor) = Unit
        override fun beforeTest(test: TestDescriptor) = Unit
        override fun afterTest(test: TestDescriptor, result: TestResult) = Unit
        override fun afterSuite(suite: TestDescriptor, r: TestResult) {
            if (suite.parent == null) println("sp2: ${r.testCount} tests, ${r.successfulTestCount} passed, ${r.failedTestCount} failed, ${r.skippedTestCount} skipped")
        }
    })
}

/** Writes contract-android/messages/ (docs/development.md, "Files that Kotlin writes and the pinned Swift opens"). */
tasks.register<JavaExec>("writeForSwift") {
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "sp2.WriteForSwiftKt"
    systemProperty("sp2.repo", repo.asFile.canonicalPath)
}

/** JVM numbers, not phone numbers. */
tasks.register<JavaExec>("measure") {
    val log = layout.buildDirectory.file("classes.log").get().asFile
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "sp2.MeasureKt"
    jvmArgs("-Xlog:class+load:file=${log.path}:none:filecount=0")
    args(log.path)
    systemProperty("sp2.repo", repo.asFile.canonicalPath)
}

/** Only on a Mac: CryptoKit, the seam and our own check judge the same signatures. `-Pseed=<n>` asks for others. */
val compareTool = tasks.register<Exec>("compareTool") {
    val tool = layout.buildDirectory.file("compare/verify").get().asFile
    inputs.file("compare/verify.swift")
    outputs.file(tool)
    doFirst { tool.parentFile.mkdirs() }
    commandLine("swiftc", "-O", "-module-cache-path", tool.resolveSibling("modules").path, "-o", tool.path, "compare/verify.swift")
}

tasks.register<JavaExec>("compareWithCryptoKit") {
    dependsOn(compareTool)
    val folder = layout.buildDirectory.dir("compare").get().asFile
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "sp2.CompareKt"
    args(providers.gradleProperty("seed").getOrElse("20261227"), folder.path, folder.resolve("verify").path)
    systemProperty("sp2.repo", repo.asFile.canonicalPath)
}

// Negative controls: the code under test with one fault each. The same tests run on each copy, and expected-failures.tsv names those
// that must fail, and how. A failure that is not named there, one that is named and does not come, and one of another kind stop the build:
// a file that cannot be read never passes for a fault that was seen.
class Fault(val file: String, val from: String, val to: String)

val faults = mapOf(
    "wrongSealLabel" to Fault("Envelope.kt", "\"plain.hpke.v1\"", "\"plain.hpke.v2\""),
    "wrongSignatureLabel" to Fault("Envelope.kt", "\"plain.envelope.v1\"", "\"plain.envelope.v2\""),
    "wrongPskId" to Fault("DeviceJoin.kt", "\"plain.devicejoin.psk.v1\"", "\"plain.devicejoin.psk.v2\""),
    "swappedSender" to Fault("Envelope.kt", "id(senderAccount).id(senderDevice).id(recipientAccount)", "id(recipientAccount).id(senderDevice).id(senderAccount)"),
    "noRecipientKeyCheck" to Fault("DeviceJoin.kt", "if (!isKeyOfCode)", "if (false && !isKeyOfCode)"),
    "noPaddingCheck" to Fault("Envelope.kt", "if ((r.offset until p.size).any {", "if (false && (r.offset until p.size).any {"),
    "noOddSignatures" to Fault("BouncyCastleCrypto.kt", "return if (usual)", "return if (true || usual)"),
    "noClearing" to Fault("DeviceJoin.kt", "            plain.fill(0)\n", ""),
)

val negativeControls = tasks.register("negativeControls") { description = "Each fault must make tests fail" }

faults.forEach { (name, fault) ->
    val copy = tasks.register<Sync>("${name}Source") {
        from("src/main/kotlin")
        into(layout.buildDirectory.dir("faults/$name"))
        val target = layout.buildDirectory.file("faults/$name/sp2/${fault.file}")
        val (from, to) = fault.from to fault.to
        doLast {
            val text = target.get().asFile.readText()
            check(text.split(from).size == 2) { "$name: the line to break is not there exactly once" }
            target.get().asFile.writeText(text.replace(from, to))
        }
    }
    val set = sourceSets.create(name) {
        kotlin.srcDir(copy)
        compileClasspath += sourceSets.main.get().compileClasspath
    }
    tasks.named<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>("compile${name.replaceFirstChar(Char::uppercase)}Kotlin") {
        compilerOptions.allWarningsAsErrors = false
    }
    val run = tasks.register<Test>("${name}Test") {
        common()
        testClassesDirs = sourceSets.test.get().output.classesDirs
        classpath = set.output + (sourceSets.test.get().runtimeClasspath - sourceSets.main.get().output)
        filter { excludeTestsMatching("sp2.BouncyCastleTest"); excludeTestsMatching("sp2.ConscryptTest") }
        ignoreFailures = true
        val results = reports.junitXml.outputLocation
        val table = layout.projectDirectory.file("expected-failures.tsv").asFile
        inputs.file(table)
        doLast {
            val expected = table.readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split("\t") }.filter { it[0] == name }
            val ran = mutableMapOf<String, String?>()      // each test, and how it failed
            results.get().asFile.listFiles { f -> f.extension == "xml" }!!.sorted().forEach { file ->
                val cases = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("testcase")
                for (i in 0 until cases.length) {
                    val case = cases.item(i) as org.w3c.dom.Element
                    val failure = case.getElementsByTagName("failure").item(0) as org.w3c.dom.Element?
                    val test = case.getAttribute("classname").removePrefix("sp2.") + ": " + case.getAttribute("name").removeSuffix("()")
                    check(ran.put(test, failure?.getAttribute("message")?.lines()?.first()) == null) { "$name: two tests are called $test" }
                }
            }
            val failed = ran.filterValues { it != null }
            // A row may name several tests, and each of them must fail.
            fun names(row: List<String>, test: String) = Regex(row[1]).matches(test)
            val wrong = expected.filter { row -> ran.keys.none { names(row, it) } }.map { "no such test: ${it[1]}" } +
                ran.keys.filter { test -> test !in failed && expected.any { names(it, test) } }.map { "did not fail: $it" } +
                failed.filter { (test, how) -> expected.none { names(it, test) && Regex(it[2]).matches(how!!) } }.map { (test, how) -> "failed and is not expected to, or not like this: $test\t$how" }
            check(expected.isNotEmpty() && wrong.isEmpty()) { "$name:\n" + wrong.joinToString("\n") }
            println("fault $name: ${failed.size} of ${ran.size} tests fail, each one as expected")
        }
    }
    negativeControls { dependsOn(run) }
}
