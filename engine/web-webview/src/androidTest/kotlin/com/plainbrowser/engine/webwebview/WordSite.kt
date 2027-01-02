package com.plainbrowser.engine.webwebview

import android.content.Context
import java.io.File
import java.io.IOException

/** A site that leaves one word in each store that a page has, and the search for them in the app's files. @param site the open one */
internal class WordSite(private val site: () -> TestSite) {
    /** One word for each store, with no part in common, to be found in the files. */
    val words = mapOf(
        "cookie" to "Qw7ZkVx2Rt9LmBf4", "local" to "Hs3NcYp8Jd5TgXe1", "indexed" to "Bn2PlEy9Sc6DjGh3", "caches" to "Tx8RmCu1Vb7KwAo5", "worker" to "Lf4JzIs0Np3QeYd6",
        "http" to "Gk9OhXt5Wr2BvUa8", "etag" to "Ey1MdPf7Zn6HcSj0", "redirect" to "Ci5VgLb3Xq8NuTw2", "password" to "Rz4KjWm9Fd1QsPy6", "host" to "wq7zk4hv9tx2",
        "made" to "Jx6TcRq3Ym9ZaVn5",
    )
    fun word(store: String) = words.getValue(store)
    val origin = "http://${word("host")}.localhost:$PORT"
    private val login = "Basic " + java.util.Base64.getEncoder().encodeToString("ann:${word("password")}".toByteArray())

    fun open() = TestSite(at = PORT, answer = { path -> answer(path) }) { null }

    fun answer(path: String): String? = when (path.substringBefore('?')) {
        "/fill" -> raw("200 OK", FILL.replace("WORD_LOCAL", word("local")).replace("WORD_INDEXED", word("indexed")).replace("WORD_CACHES", word("caches")), "Cache-Control: no-store", "Set-Cookie: c=${word("cookie")}; Max-Age=99999; HttpOnly", "Accept-CH: Sec-CH-UA-Model")
        "/peek" -> raw("200 OK", PEEK, "Cache-Control: no-store")
        "/worker.js" -> raw("200 OK", "/* ${word("worker")} */ onfetch = () => {};", "Cache-Control: no-store")
        "/kept" -> raw("200 OK", word("http"), "Cache-Control: max-age=99999")
        "/tagged" -> raw("200 OK", "tagged", "Cache-Control: no-cache", "ETag: \"${word("etag")}\"")
        "/moved" -> raw("301 Moved", "", "Location: /there?${word("redirect")}", "Cache-Control: max-age=99999")
        "/there" -> raw("200 OK", "there", "Cache-Control: no-store")
        "/secret" -> if (site().header(path, "Authorization") == login) raw("200 OK", "<title>let in</title>", "Cache-Control: no-store") else raw("401 No", "<title>kept out</title>", "WWW-Authenticate: Basic realm=\"r\"", "Cache-Control: no-store")
        else -> null
    }

    class Disk(val folder: String?, val words: Map<String, List<String>>, val files: List<String>)

    /** In which files of the profile each word stands, and whatever else is there. While the name is not listed: in those of all profiles. */
    fun disk(app: Context, name: String): Disk {
        val list = app.dataDir.resolve("app_webview/pref_store")
        val folder = Regex("""\{[^{}]*"${Regex.escape(name)}"[^{}]*\}""").find(if (list.isFile) list.readText() else "")?.value?.let { Regex("Profile \\d+").find(it)?.value }
        val roots = app.dataDir.within().filter { it.isDirectory && if (folder != null) it.name == folder else it.name.startsWith("Profile ") }
        val files = roots.flatMap { root -> root.within().filter { it.isFile && it.length() > 0 } }.associateBy { it.relativeTo(app.dataDir).path }
        return Disk(folder, among(files), files.map { (path, file) -> "$path ${file.length()}" })
    }

    /** All that lies there. The engine deletes folders meanwhile, and Kotlin's own walk ends with a fault at one that has just gone. */
    private fun File.within(): List<File> = listFiles().orEmpty().flatMap { listOf(it) + if (it.isDirectory) it.within() else emptyList() }

    /** In which of the files each word stands, in the letters of a page, of the engine and of a file's name. */
    private fun among(files: Map<String, File>): Map<String, List<String>> {
        val shapes = words.mapValues { (_, word) -> listOf(Charsets.ISO_8859_1, Charsets.UTF_16LE, Charsets.UTF_16BE).map { String(word.toByteArray(it), Charsets.ISO_8859_1) } }
        val found = words.mapValues { ArrayList<String>() }
        // One text at a time: together they may be more than the app has room for.
        for ((path, file) in files) {
            // It may go while it is read.
            val text = try { String(file.readBytes(), Charsets.ISO_8859_1) } catch (_: IOException) { "" }
            for ((store, word) in words) if (word in path || shapes.getValue(store).any { it in text }) found.getValue(store) += path
        }
        return found.filterValues { it.isNotEmpty() }
    }

    /** As [disk], in all that the app has, wherever it lies. */
    fun everywhere(app: Context) = among(app.dataDir.within().filter { it.isFile && it.length() > 0 }.associateBy { it.relativeTo(app.dataDir).path })

    companion object {
        const val PORT = 18_473

        fun raw(status: String, body: String, vararg heads: String) =
            "HTTP/1.1 $status\r\nContent-Type: ${if (body.startsWith("/*")) "text/javascript" else "text/html"}\r\nContent-Length: ${body.length}\r\nConnection: close\r\n${heads.joinToString("") { "$it\r\n" }}\r\n$body"

        const val FILL = """<title>begun</title><script>(async () => {
            localStorage.l = 'WORD_LOCAL';
            const db = await new Promise((yes, no) => { const o = indexedDB.open('d'); o.onupgradeneeded = () => o.result.createObjectStore('s'); o.onsuccess = () => yes(o.result); o.onerror = no; });
            await new Promise((yes) => { const t = db.transaction('s', 'readwrite'); t.objectStore('s').put('WORD_INDEXED', 1); t.oncomplete = yes; });
            await (await caches.open('c')).put('/put', new Response('WORD_CACHES'));
            await navigator.serviceWorker.register('/worker.js');
            await navigator.serviceWorker.ready;
            for (const it of ['/kept', '/tagged', '/moved']) await (await fetch(it)).text();
            document.title = 'done';
        })().catch((e) => { document.title = 'failed: ' + e; })</script>"""

        /** What only the cache may answer says so when it cannot. */
        const val PEEK = """<title>begun</title><script>(async () => {
            const kept = async (it) => { try { const a = await fetch(it, {cache: 'only-if-cached', mode: 'same-origin', redirect: 'manual'}); return a.ok || a.type === 'opaqueredirect'; } catch (e) { return false; } };
            const all = {
                'local-storage': localStorage.length > 0, 'indexed-db': (await indexedDB.databases()).length > 0, 'cache-storage': (await caches.keys()).length > 0,
                'service-worker': (await navigator.serviceWorker.getRegistrations()).length > 0, 'http-cache': await kept('/kept'), 'cached-etag': await kept('/tagged'), 'cached-redirect': await kept('/moved'),
            };
            document.title = 'done ' + Object.entries(all).map(([k, v]) => k + '=' + v).join(' ');
        })().catch((e) => { document.title = 'failed: ' + e; })</script>"""
    }
}
