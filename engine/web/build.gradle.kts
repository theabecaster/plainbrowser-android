plugins { id("plain.android.library") }

dependencies {
    implementation(project(":core:browser-core"))
    implementation(project(":core:storage"))
    implementation(project(":core:http"))
    implementation(project(":core:signposts"))
    implementation(project(":platform:android"))
    implementation(libs.coroutines.core)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platformLauncher)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    // Longer orders of events than those of every run: -Pplain.eventOrders=5 takes some minutes.
    providers.gradleProperty("plain.eventOrders").orNull?.let { systemProperty("plain.eventOrders", it) }
    // LoadWayTests: of how many pairs of loads it takes one.
    providers.gradleProperty("plain.loadOrders").orNull?.let { systemProperty("plain.loadOrders", it) }
}
