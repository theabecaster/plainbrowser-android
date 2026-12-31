plugins { id("plain.jvm.library") }

dependencies {
    implementation(project(":core:browser-core"))
}

// The iPhone's pages, for TestServer: packed, because the server runs on the device too, inside the test's process.
val testPages = tasks.register<Sync>("testPages") {
    from(rootDir.resolve("contract/test-pages")) { into("test-pages") }
    into(layout.buildDirectory.dir("test-pages"))
}
sourceSets.main { resources.srcDir(testPages) }
