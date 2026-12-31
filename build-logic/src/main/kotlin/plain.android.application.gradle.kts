plugins {
    id("com.android.application")
}

plainModule()
plainAndroid(android)

plainApp(android, androidComponents)

tasks.named("plainLint") { dependsOn("lint") }
