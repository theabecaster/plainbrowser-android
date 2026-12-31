plugins { id("plain.jvm.library") }

dependencies {
    implementation(project(":core:browser-core"))
    implementation(libs.bouncycastle)
}

// The rules the pinned iPhone code wrote down, and what Kotlin wrote for it (contract-android): a new file there runs the tests again.
tasks.test {
    val folders = listOf("contract/vectors/messages", "contract/messages-fixtures", "contract-android/messages")
    inputs.files(folders.map { fileTree(rootDir.resolve(it)) }).withPathSensitivity(PathSensitivity.RELATIVE)
    // Other files, for a trial of a new contract (Vectors.kt).
    val given = providers.environmentVariable("CONTRACT_FILES")
    inputs.property("CONTRACT_FILES", given).optional(true)
    if (given.isPresent) inputs.files(fileTree(given.get()), fileTree("${given.get()}-android")).withPathSensitivity(PathSensitivity.RELATIVE)
}

// The emoji tables and the characters the tests here stand on. :engine:messages-android compares the tables with those of a real phone, and
// :engine:messages reads bodies with them.
val phoneTables = tasks.register<Jar>("phoneTables") {
    archiveClassifier = "phone-tables"
    from(sourceSets.test.get().output.classesDirs) { include("**/IPhoneEmoji*.class", "**/PhoneOfUnicode*.class", "**/JvmCharacters*.class") }
}
configurations.consumable("phoneTables") { outgoing.artifact(phoneTables) }
