import com.android.build.api.variant.HasDeviceTests
import com.android.build.api.variant.LibraryAndroidComponentsExtension
import org.gradle.api.DefaultTask
import org.gradle.api.Project
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.register
import org.gradle.process.ExecOperations
import javax.inject.Inject

/**
 * Keys and certificates for `localhost`, for the secure pages of a module's phone tests: the keys as an asset, and the certificate of `page` as a resource that the test
 * app's network configuration trusts. Nobody trusts `stranger`, and the time of `expired` is over. Made by the build, so that no key lies in the repository and none
 * runs out.
 */
fun Project.pageTestCertificate() {
    val task = tasks.register<PageTestCertificate>("pageTestCertificate") {
        group = "build"
        description = "Makes the certificate that the phone tests' own https pages have."
    }
    extensions.getByType<LibraryAndroidComponentsExtension>().onVariants { variant ->
        (variant as? HasDeviceTests)?.deviceTests?.values?.forEach {
            it.sources.assets!!.addGeneratedSourceDirectory(task, PageTestCertificate::assets)
            it.sources.res!!.addGeneratedSourceDirectory(task, PageTestCertificate::resources)
        }
    }
}

abstract class PageTestCertificate @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:OutputDirectory abstract val assets: DirectoryProperty
    @get:OutputDirectory abstract val resources: DirectoryProperty

    @TaskAction fun make() {
        val store = assets.get().asFile.apply { deleteRecursively(); mkdirs() }.resolve("page-tests.p12")
        val certificate = resources.get().asFile.apply { deleteRecursively() }.resolve("raw").apply { mkdirs() }.resolve("page_tests_certificate.der")
        fun keytool(alias: String, vararg arguments: String) = exec.exec {
            // Android does not read the newer form of such a file everywhere.
            commandLine("${System.getProperty("java.home")}/bin/keytool", "-J-Dkeystore.pkcs12.legacy", *arguments, "-keystore", store.path, "-storetype", "PKCS12", "-storepass", "page-tests", "-alias", alias)
        }
        fun make(alias: String, vararg time: String) = keytool(alias, "-genkeypair", "-keyalg", "EC", "-groupname", "secp256r1", "-dname", "CN=localhost", "-ext", "SAN=dns:localhost", *time)
        // A day old, so that no clock of a phone or an emulator is behind them.
        make("page", "-startdate", "-1d", "-validity", "3650")
        make("stranger", "-startdate", "-1d", "-validity", "3650")
        make("expired", "-startdate", "-30d", "-validity", "10")
        keytool("page", "-exportcert", "-file", certificate.path)
    }
}
