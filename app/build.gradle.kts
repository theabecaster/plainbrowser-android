plugins { id("plain.android.application") }

android {
    defaultConfig.testInstrumentationRunner = "com.plainbrowser.app.JoiningRunner"
    packaging.resources.excludes += setOf("META-INF/LICENSE*", "META-INF/NOTICE*")
}

android.androidResources {
    // The phone's per-app language list shows the languages of :platform:strings; src/main/res/resources.properties names the first.
    generateLocaleConfig = true
    // A library's words in a third language would stand between ours.
    localeFilters += listOf("en", "es")
    // The blocker maps its engines out of the installed app. Compressed, each start would unpack 9 MB before the first page (docs/plan/02, 2.4).
    noCompress += "engine"
}

// ML Kit, Cast and the referrer spike come from the switches (build-logic, AppVariants.kt).
dependencies {
    implementation(libs.coroutines.core)
    implementation(libs.androidx.activity)
    implementation(project(":core:browser-core"))
    implementation(project(":core:storage"))
    implementation(project(":core:shared"))
    implementation(project(":core:http"))
    implementation(project(":core:signposts"))
    implementation(project(":platform:android"))
    implementation(project(":platform:strings"))
    implementation(project(":engine:web"))
    implementation(project(":engine:web-webview"))
    implementation(project(":engine:content-blocking"))
    implementation(project(":engine:reader"))
    implementation(project(":engine:intelligence"))
    implementation(project(":engine:import"))
    implementation(project(":engine:listen"))
    implementation(project(":engine:listen-android"))
    implementation(project(":engine:system-sync"))
    implementation(project(":ui:design-system"))
    implementation(project(":ui:design-system-compose"))
    implementation(project(":ui:soundtrack"))
    implementation(project(":ui:tab-gallery"))
    implementation(project(":ui:shell"))
    implementation(project(":ui:feature:sheets"))
    implementation(project(":ui:feature:intro"))
    implementation(project(":ui:widget"))

    // Messages and the account (docs/plan/01, 2.4). :google:referrer joins with 05 M11.5.
    "fullImplementation"(libs.androidx.work)
    // The debug build's stand-in for the store of Messages (src/fullDebug).
    "fullImplementation"(project(":core:sqlite"))
    "fullImplementation"(project(":core:messages-core"))
    "fullImplementation"(project(":engine:messages"))
    "fullImplementation"(project(":engine:messages-android"))
    "fullImplementation"(project(":engine:nearby"))
    "fullImplementation"(project(":engine:handoff"))
    "fullImplementation"(project(":engine:cloud-sync"))
    "fullImplementation"(project(":engine:cloud-sync-android"))
    "fullImplementation"(project(":ui:feature:passport"))
    "fullImplementation"(project(":ui:feature:messages"))
    "fullImplementation"(project(":ui:feature:comments"))
    "fullImplementation"(project(":google:push"))
    "fullImplementation"(project(":google:credentials"))

    testImplementation(libs.junit4)
    testImplementation(project(mapOf("path" to ":core:browser-core", "configuration" to "noFolderFlush")))
    androidTestImplementation(project(":testing:phone"))
    androidTestImplementation(libs.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.extJunit)
}

/** SQLite's library for this host, by way of :core:sqlite: the windows' tests read real stored tabs. */
val hostSQLite = configurations.create("hostSQLite") {
    isCanBeConsumed = false
    dependencies.add(project.dependencies.project(":core:sqlite"))
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named("plain-library"))
        attribute(Attribute.of("plain.library", String::class.java), "host")
    }
}
tasks.withType<Test>().configureEach {
    val folder: FileCollection = files(hostSQLite)
    inputs.files(folder).withPathSensitivity(PathSensitivity.RELATIVE)
    doFirst { systemProperty("java.library.path", folder.singleFile.path) }
    // The classes of TabFileOrders take minutes each, and run side by side.
    maxParallelForks = minOf(3, gradle.startParameter.maxWorkerCount)
    // TabFileOrders: how many events of a tab it puts into every order.
    providers.gradleProperty("plain.tabOrders").orNull?.let { systemProperty("plain.tabOrders", it) }
}
