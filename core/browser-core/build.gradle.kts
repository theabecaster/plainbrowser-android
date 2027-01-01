plugins { id("plain.jvm.library") }

dependencies { implementation(libs.coroutines.core) }

// The rules the pinned iPhone code wrote down: a new file there runs the tests again.
tasks.test {
    for (part in listOf("vectors/browser", "vectors/storage", "public-suffix")) {
        inputs.files(fileTree(rootDir.resolve("contract/$part"))).withPathSensitivity(PathSensitivity.RELATIVE)
    }
    inputs.file(rootDir.resolve("parity/held/vectors/browser/splash.json")).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(rootDir.resolve("contract/vectors/messages/share-input.json")).withPathSensitivity(PathSensitivity.RELATIVE)
}

// For the walks of :engine:messages and :app. The tests here reach what is internal, and no other module can.
val noFolderFlush = tasks.register<Jar>("noFolderFlush") {
    archiveClassifier = "no-folder-flush"
    from(sourceSets.test.get().output.classesDirs) { include("**/NoFolderFlush*.class", "**/UnflushedFolders*.class") }
}
configurations.consumable("noFolderFlush") { outgoing.artifact(noFolderFlush) }
