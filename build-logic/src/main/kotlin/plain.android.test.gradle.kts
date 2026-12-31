// For :uitests and :benchmark: a test APK of its own. Its target is :app.
plugins {
    id("com.android.test")
}

plainModule(testOnly = true)
plainAndroid(android)

plainAppTest(android, androidComponents)

android {
    defaultConfig.targetSdk = PlainSdk.TARGET
}
