import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class IsolationRulesTest {
    private val real = IsolationRules(gradleDir.resolve("isolation.tsv").readText())
    private val app = "ui/shell/src/main/kotlin/A.kt"
    private val test = "uitests/src/main/kotlin/A.kt"

    @Test fun theAppReachesAPersonsStateNowhereElse() {
        for (code in listOf(
            "context.getSharedPreferences(\"a\", 0)", "val file = File(context.filesDir, \"a\")", "context.cacheDir", "context.getDatabasePath(\"a\")",
            "Environment.getExternalStorageDirectory()", "CookieManager.getInstance()", "getSystemService(ClipboardManager::class.java)",
            "MediaStore.Images.Media.EXTERNAL_CONTENT_URI", "ShortcutManagerCompat.pushDynamicShortcut(a, b)", "NotificationManagerCompat.from(a)",
            "KeyStore.getInstance(\"AndroidKeyStore\")", "packageManager.setComponentEnabledSetting(a, 1, 0)", "WorkManager.getInstance(a)",
        )) {
            val found = real.faults(app, "\n$code")
            assertTrue(found.isNotEmpty() && found.all { it.startsWith("$app:2: ") }) { "$code: $found" }
            assertEquals(emptyList<String>(), real.faults("ui/shell/src/androidTest/kotlin/A.kt", code))
            assertEquals(emptyList<String>(), real.faults("testing/support/src/main/kotlin/A.kt", code))
        }
        assertEquals(emptyList<String>(), real.faults(app, "// context.filesDir\n/* the ClipboardManager\n */ val a = \"https://a\" // MediaStore\nval profile = 1"))
        assertEquals(1, real.faults(app, "val a = \"//\"; context.filesDir").size)
        // The way to answer a page's question holds nothing.
        assertEquals(emptyList<String>(), real.faults(app, "import android.webkit.GeolocationPermissions.Callback"))
        assertEquals(1, real.faults(app, "import android.webkit.GeolocationPermissions").size)
    }

    /** To ask for Android's picker or camera reaches no picture; what lies in the store is caught however it is named. */
    @Test fun thePickerMayBeAskedForAndTheStoreNotRead() {
        val import = "import android.provider.MediaStore"
        for (code in listOf(
            "$import\nval a = Intent(MediaStore.ACTION_PICK_IMAGES).putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, MediaStore.getPickImagesMaxLimit())",
            "$import // for the picker\nval a = MediaStore\n    .ACTION_IMAGE_CAPTURE", "$import.ACTION_PICK_IMAGES",
        )) assertEquals(emptyList<String>(), real.faults(app, code), code)
        for (code in listOf(
            "$import\nval a = MediaStore.ACTION_PICK_IMAGES\nval b = MediaStore.Images.Media.EXTERNAL_CONTENT_URI", "$import\n\nval a = MediaStore.getVersion(context)",
            "$import\n\nval a = MediaStore.createWriteRequest(b, c)", "$import\n\nval a = MediaStore::class", "$import\n\nval a = MediaStore.ACTION",
            "$import as Store\nval a = Store.Images.Media.EXTERNAL_CONTENT_URI", "$import.Images", "$import.*", "$import.Downloads as D",
            "val a = android.provider.MediaStore.Files.getContentUri(b)", "$import\n\nval a = MediaStore.getPickImagesMaxLimitless()",
        )) assertEquals(1, real.faults(app, code).size, code)
    }

    @Test fun aListedFileAsksTestIsolation() {
        val rules = IsolationRules("app\tClipboardManager\ta/A.kt,a/B.kt\tthe clipboard")
        assertEquals(emptyList<String>(), rules.faults("a/A.kt", "if (TestIsolation.isActive) return\nClipboardManager()"))
        assertEquals(1, rules.faults("a/A.kt", "// TestIsolation\nClipboardManager()").size)
        assertEquals(emptyList<String>(), rules.faults("a/A.kt", "val a = 1"))
        assertEquals(1, rules.faults("a/C.kt", "if (TestIsolation.isActive) return\nClipboardManager()").size)
        assertEquals(listOf("gradle/isolation.tsv names a/B.kt, which does not exist"), rules.unused(listOf("a/A.kt")))
        assertThrows(IllegalArgumentException::class.java) { IsolationRules("app\tx\t-") }
    }

    @Test fun aTestStartsPlainOnlyThroughTheHelper() {
        for (code in listOf("context.startActivity(intent)", "startActivityAndWait()", "device.executeShellCommand(\"am start -n a/b\")", "startApp(\"a\")", "shell(\"pm clear a\")", "Uri.parse(\"plainbrowser.dev://x\")"))
            assertEquals(1, real.faults(test, code).size, code)
        assertEquals(emptyList<String>(), real.faults(app, "context.startActivity(intent)"))
        assertEquals(emptyList<String>(), real.faults(test, "IsolatedApp().launch()"))
    }
}
