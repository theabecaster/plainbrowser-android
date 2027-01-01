import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ManifestRulesTest {
    private val table = """
        # a comment
        application	allowBackup=false	every	-	A1.1	x
        application	dataExtractionRules=@xml/nothing_leaves	every	-	A1.1	x
        permission	android.permission.INTERNET	every	-	A1.1	x
        permission	android.permission.CAMERA	every	-	7.18	x
        permission	android.permission.RECEIVE_BOOT_COMPLETED	full	-	A1.2	x
        declared	${'$'}{applicationId}.PRIVATE	every	-	A1.1	x
        query	android.speech.RecognitionService	every	-	A1.1	x
        query	package:org.mozilla.firefox	every	-	E10	x
        activity	com.plainbrowser.app.BrowserActivity	every	closed	A1.3	x
        activity	com.plainbrowser.app.TestWindow	debug,benchmark+dev	closed	F4.1	x
        service	x.Job	every	android.permission.BIND_JOB_SERVICE	A1.1	x
        receiver	x.Open	every	open	A1.1	x
        provider	androidx.startup.InitializationProvider	every	closed	A1.2	x
        startup	x.Lifecycle	every	-	A1.2	x
        meta-data	firebase_messaging_auto_init_enabled=false	full	-	A1.1	x
    """.trimIndent()

    private val whole = """
        <uses-permission android:name="android.permission.INTERNET"/>
        <permission android:name="com.plainbrowser.android.PRIVATE" android:protectionLevel="signature"/>
        <queries><intent><action android:name="android.speech.RecognitionService"/></intent></queries>
    """
    private val attributes = """android:allowBackup="false" android:dataExtractionRules="@xml/nothing_leaves""""
    private val inside = """
        <service android:name="x.Job" android:exported="true" android:permission="android.permission.BIND_JOB_SERVICE"/>
        <receiver android:name="x.Open" android:exported="true"/>
    """

    private fun manifest(outside: String = whole, application: String = attributes, inside: String = this.inside) =
        """<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.plainbrowser.android">$outside<application android:label="Plain" $application>$inside</application></manifest>"""

    private fun faults(text: String, build: String = "prodBrowserRelease", done: String = "F4.1, A1.1", table: String = this.table) =
        ManifestRules(table, "**Steps done:** $done.\n").faults(build, text)

    @Test fun whatTheDoneStepsBringPasses() = assertEquals(emptyList<String>(), faults(manifest()))

    @Test fun anEntryBeforeItsStepFails() = assertEquals(
        listOf("permission android.permission.CAMERA comes with step 7.18, which is not done"),
        faults(manifest(whole + """<uses-permission android:name="android.permission.CAMERA"/>""")),
    )

    /** Dictate and a page both need the microphone: the step that is done first brings it. */
    @Test fun twoStepsMayBringOneEntry() {
        val both = "$table\npermission\tx.MIC\tevery\t-\t7.18\tx\npermission\tx.MIC\tevery\t-\tP3-08\tx"
        val mic = manifest(whole + """<uses-permission android:name="x.MIC"/>""")
        assertEquals(emptyList<String>(), faults(mic, done = "F4.1, A1.1, P3-08", table = both))
        assertEquals(listOf("permission x.MIC is missing (step P3-08)"), faults(manifest(), done = "F4.1, A1.1, P3-08", table = both))
        assertEquals(listOf("permission x.MIC comes with step 7.18, which is not done"), faults(mic, table = both))
    }

    @Test fun aMissingEntryFails() {
        assertEquals(listOf("permission android.permission.INTERNET is missing (step A1.1)"), faults(manifest(whole.replace("""<uses-permission android:name="android.permission.INTERNET"/>""", ""))))
        assertEquals(
            listOf("permission android.permission.CAMERA is missing (step 7.18)"), faults(manifest(), done = "F4.1, A1.1, 7.18"),
        )
    }

    /** The plan is not published: without it nobody asks for the step, and an entry without a row or with another door is a fault all the same. */
    @Test fun withoutThePlanEachEntryNeedsItsRowAndItsDoor() {
        fun faults(text: String) = ManifestRules(table, null).faults("prodBrowserRelease", text)
        assertEquals(emptyList<String>(), faults(manifest(whole + """<uses-permission android:name="android.permission.CAMERA"/>""")))
        assertEquals(
            listOf("permission x.NEW stands in no row of gradle/manifest.tsv for this build"), faults(manifest(whole + """<uses-permission android:name="x.NEW"/>""")),
        )
        assertEquals(
            listOf("receiver x.Open: its door must be open, and is closed"), faults(manifest(inside = inside.replace("""x.Open" android:exported="true"""", """x.Open" android:exported="false""""))),
        )
    }

    @Test fun anEntryThatNobodyListedFails() = assertEquals(
        listOf("permission android.permission.FOREGROUND_SERVICE stands in no row of gradle/manifest.tsv for this build"),
        faults(manifest(whole + """<uses-permission android:name="android.permission.FOREGROUND_SERVICE"/>""")),
    )

    @Test fun anotherValueOfAnAttributeFails() = assertEquals(
        listOf("application allowBackup=true stands in no row of gradle/manifest.tsv for this build", "application allowBackup=false is missing (step A1.1)"),
        faults(manifest(application = attributes.replace("false", "true"))),
    )

    /** An attribute that decides something and is new must be read by somebody. */
    @Test fun everyAttributeCountsButLooks() {
        assertEquals(emptyList<String>(), faults(manifest(application = attributes + """ android:icon="@mipmap/x" android:theme="@style/x" android:supportsRtl="true"""")))
        assertEquals(
            listOf("application backupAgent=x.Agent stands in no row of gradle/manifest.tsv for this build"), faults(manifest(application = attributes + """ android:backupAgent="x.Agent"""")),
        )
    }

    /** Before the first unlock after a restart: Plain takes what it has for lost there. */
    @Test fun whatRunsBeforeTheFirstUnlockIsListed() {
        assertEquals(
            listOf("before-unlock x.Open stands in no row of gradle/manifest.tsv for this build"),
            faults(manifest(inside = inside.replace("""android:name="x.Open"""", """android:name="x.Open" android:directBootAware="true""""))),
        )
        assertEquals(emptyList<String>(), faults(manifest(inside = inside.replace("""android:name="x.Open"""", """android:name="x.Open" android:directBootAware="false""""))))
        assertEquals(
            listOf("application directBootAware=true stands in no row of gradle/manifest.tsv for this build"), faults(manifest(application = attributes + """ android:directBootAware="true"""")),
        )
    }

    @Test fun aRowCountsForItsBuildsAlone() {
        val boot = """<uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED"/>"""
        val firebase = """<meta-data android:name="firebase_messaging_auto_init_enabled" android:value="false"/>"""
        val startup = """<provider android:name="androidx.startup.InitializationProvider" android:exported="false"><meta-data android:name="x.Lifecycle" android:value="androidx.startup"/></provider>"""
        val done = "F4.1, A1.1, A1.2"
        assertEquals(emptyList<String>(), faults(manifest(whole + boot, inside = inside + firebase + startup), "prodFullRelease", done))
        assertEquals(
            listOf("permission android.permission.RECEIVE_BOOT_COMPLETED stands in no row of gradle/manifest.tsv for this build", "meta-data firebase_messaging_auto_init_enabled=false stands in no row of gradle/manifest.tsv for this build"),
            faults(manifest(whole + boot, inside = inside + firebase + startup), "prodBrowserRelease", done),
        )
        val testWindow = """<activity android:name="com.plainbrowser.app.TestWindow" android:exported="false"/>"""
        assertEquals(emptyList<String>(), faults(manifest(inside = inside + testWindow), "devBrowserDebug"))
        assertEquals(emptyList<String>(), faults(manifest(inside = inside + testWindow), "devBrowserBenchmark"))
        assertEquals(1, faults(manifest(inside = inside + testWindow), "devBrowserTraffic").size)
    }

    @Test fun aDoorThatStandsOpenFails() {
        assertEquals(
            listOf("service x.Job: its door must be android.permission.BIND_JOB_SERVICE, and is open"),
            faults(manifest(inside = inside.replace(""" android:permission="android.permission.BIND_JOB_SERVICE"""", ""))),
        )
        assertEquals(
            listOf("receiver x.Open: its door must be open, and is closed"), faults(manifest(inside = inside.replace("""x.Open" android:exported="true"""", """x.Open" android:exported="false""""))),
        )
        // Without a word it is closed. With a filter as well, Android refuses the app.
        assertEquals(listOf("receiver x.Open: its door must be open, and is closed"), faults(manifest(inside = inside.replace("""x.Open" android:exported="true"""", """x.Open""""))))
    }

    @Test fun anInitializerCountsByItsName() {
        val startup = """<provider android:name="androidx.startup.InitializationProvider" android:exported="false"><meta-data android:name="x.Lifecycle" android:value="androidx.startup"/><meta-data android:name="androidx.work.WorkManagerInitializer" android:value="androidx.startup"/></provider>"""
        assertEquals(
            listOf("startup androidx.work.WorkManagerInitializer stands in no row of gradle/manifest.tsv for this build"), faults(manifest(inside = inside + startup), done = "A1.1, A1.2, F4.1"),
        )
    }

    @Test fun whatTheShellMayMeasureIsListed() = assertEquals(
        listOf("profileable shell=true stands in no row of gradle/manifest.tsv for this build"), faults(manifest(inside = inside + """<profileable android:shell="true"/>""")),
    )

    @Test fun aRowIsWhole() {
        assertEquals(listOf("gradle/manifest.tsv: 6 cells expected in: permission x"), faults(manifest(), table = "$table\npermission\tx".trimIndent()).map { it.replace("\t", " ") })
        assertEquals(listOf("gradle/manifest.tsv: service y needs a door: closed, open or a permission"), faults(manifest(), table = "$table\nservice\ty\tevery\t-\tA9\tx"))
        assertEquals(listOf("gradle/manifest.tsv: a kind it does not know in: thing y"), faults(manifest(), table = "$table\nthing\ty\tevery\t-\tA9\tx"))
    }

    private val domains = listOf("root", "file", "database", "sharedpref", "external", "device_root", "device_file", "device_database", "device_sharedpref")
    private fun section(name: String, left: List<String> = domains) = "<$name>" + left.joinToString("") { """<exclude domain="$it" path="."/>""" } + "</${name.substringBefore(' ')}>"
    private fun rules(vararg sections: String) = "<data-extraction-rules>${sections.joinToString("")}</data-extraction-rules>"
    private val everyWay = arrayOf(section("cloud-backup"), section("device-transfer"), section("cross-platform-transfer platform=\"ios\""))

    @Test fun nothingLeavesByAnyWay() {
        assertEquals(emptyList<String>(), leavingFaults(rules(*everyWay)))
        assertEquals(listOf("no section device-transfer: Android then hands over everything"), leavingFaults(rules(everyWay[0], everyWay[2])))
        assertEquals(listOf("no section cross-platform-transfer: Android then hands over everything"), leavingFaults(rules(everyWay[0], everyWay[1])))
        assertEquals(listOf("cloud-backup lets database out"), leavingFaults(rules(section("cloud-backup", domains - "database"), everyWay[1], everyWay[2])))
        assertEquals(
            listOf("device-transfer includes something"),
            leavingFaults(rules(everyWay[0], everyWay[1].replace("<exclude domain=\"root\"", "<include domain=\"file\" path=\"x\"/><exclude domain=\"root\""), everyWay[2])),
        )
        assertEquals(listOf("cloud-backup lets file out"), leavingFaults(rules(everyWay[0].replace("""domain="file" path=".""", """domain="file" path="Plain"""), everyWay[1], everyWay[2])))
    }
}
