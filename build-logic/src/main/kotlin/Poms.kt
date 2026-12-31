import org.gradle.api.Project
import org.gradle.api.logging.Logging
import org.gradle.api.provider.Provider
import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import org.w3c.dom.Element
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.xml.parsers.DocumentBuilderFactory

/** The licences in POM files. One for the whole build, so that no POM is fetched or read twice in an invocation. */
abstract class Poms : BuildService<BuildServiceParameters.None> {
    private val logger = Logging.getLogger(Poms::class.java)
    private val cache = PomCache()

    /** "group:artifact:version" to "name|address" of each licence. */
    fun licenses(project: Project, ids: Set<String>): Map<String, List<String>> = ids.associateWith { wanted ->
        cache.licenses(wanted) { id ->
            logger.info("licenseCheck reads the POM of $id")
            // One at a time: in one configuration, two versions of a library would become one.
            project.configurations.detachedConfiguration(project.dependencies.create("$id@pom")).apply { isTransitive = false }.singleFile
        }
    }

    companion object {
        fun of(project: Project): Provider<Poms> = project.gradle.sharedServices.registerIfAbsent("plainPoms", Poms::class.java) {}
    }
}

/** Reads each POM once, also when several threads ask for it: the others wait for the first. */
internal class PomCache {
    private class Pom(val licenses: List<String>, val parent: String?)

    private val read = ConcurrentHashMap<String, Pom>()

    /** A POM with no licence of its own takes its parent's. */
    fun licenses(id: String, fetch: (String) -> File): List<String> {
        val pom = read.computeIfAbsent(id) { parse(fetch(it)) }
        return pom.licenses.ifEmpty { pom.parent?.let { licenses(it, fetch) }.orEmpty() }
    }

    private fun parse(file: File): Pom {
        val factory = DocumentBuilderFactory.newInstance()
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        val root = factory.newDocumentBuilder().parse(file).documentElement
        return Pom(
            licenses = root.child("licenses")?.children("license").orEmpty().map { "${it.text("name")}|${it.text("url")}" },
            parent = root.child("parent")?.let { "${it.text("groupId")}:${it.text("artifactId")}:${it.text("version")}" },
        )
    }

    private fun Element.children(name: String): List<Element> =
        (0 until childNodes.length).map { childNodes.item(it) }.filterIsInstance<Element>().filter { it.tagName == name }

    private fun Element.child(name: String) = children(name).firstOrNull()

    private fun Element.text(name: String) = child(name)?.textContent?.trim().orEmpty()
}
