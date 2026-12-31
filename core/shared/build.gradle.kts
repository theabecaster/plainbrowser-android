plugins { id("plain.jvm.library") }

dependencies {
    implementation(project(":core:browser-core"))
}

// Plain's links as the pinned iPhone code wrote them down: a new file there runs the tests again.
tasks.test { inputs.file(rootDir.resolve("contract/vectors/browser/plain-links.json")).withPathSensitivity(PathSensitivity.RELATIVE) }
