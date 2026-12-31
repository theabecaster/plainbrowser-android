package com.plainbrowser.app

import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.PackageManager.ResolveInfoFlags
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.OutsideLinks
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** What a page's link may ask of Android (docs/plan/02, WE-016). Nothing is started here. */
@RunWith(AndroidJUnit4::class)
class OutsideIntentTests {
    private fun of(address: String, taker: String? = null) = OutsideIntent.of(address, "a.plain") { taker }

    @Test fun mailAndPhoneOnlyFillIn() {
        for ((address, action) in listOf("mailto:a@b.c" to Intent.ACTION_SENDTO, "SMS:1" to Intent.ACTION_SENDTO, "TEL:1" to Intent.ACTION_DIAL)) {
            val intent = of(address)!!
            assertEquals(address, action, intent.action)
            assertEquals(address.lowercase(), intent.dataString)
            assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK, intent.flags)
        }
    }

    @Test fun anotherAppMustBeOpenToBrowsers() {
        val intent = of("market://details?id=a")!!
        assertEquals(Intent.ACTION_VIEW to setOf(Intent.CATEGORY_BROWSABLE), intent.action to intent.categories)
    }

    @Test fun anIntentKeepsWhatItSaysAndNoReach() {
        val rights = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK
        val intent = of("intent://x/#Intent;scheme=zxing;action=a.SCAN;package=a.b;component=a.b/.Secret;launchFlags=0x${rights.toString(16)};S.word=heron;SEL;action=a.OTHER;end")!!
        assertEquals("zxing://x/", intent.dataString)
        assertEquals("a.SCAN", intent.action)
        assertEquals("a.b", intent.`package`)
        assertEquals("heron", intent.getStringExtra("word"))
        assertNull(intent.component)
        assertNull(intent.selector)
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK, intent.flags)
        assertEquals(setOf(Intent.CATEGORY_BROWSABLE), intent.categories)
    }

    @Test fun whatIsRefused() {
        for (address in listOf(
            "intent://x/#Intent;scheme=file;end", "intent://x/#Intent;scheme=content;end", "intent://x/#Intent;scheme=javascript;end", "intent://x/#Intent;scheme=a;package=a.plain;end",
            "intent:#Intent;i.count=x;end", "https://a.com", "about:blank",
            // Plain's own links, which a page follows by a real tap alone, and what hides one.
            "plainbrowser://x", "intent://x/#Intent;scheme=plainbrowser;end", "intent://x/#Intent;scheme=plainbrowser.dev;end", "intent://x/#Intent;scheme=PlainBrowser;end",
            "intent:plainbrowser://x#Intent;end", "intent:intent:plainbrowser://x#Intent;end", "intent://x/#Intent;scheme=intent;end",
        )) assertNull(address, of(address))
        for (address in listOf("intent://a.com/x#Intent;scheme=https;end", "intent:#Intent;action=a.OPEN;end", "market://details?id=a")) {
            assertNull("$address, which Plain takes", of(address, taker = "a.plain"))
            assertNotNull("$address, which another app takes", of(address, taker = "a.other"))
        }
        assertNotNull(of("intent://x/#Intent;scheme=a;package=a.plain.other;end"))
    }

    /** Android's reader throws more than it names, and the page writes what it likes: a page to go to or nothing comes of it, and never a reach into an app. */
    @Test fun nonsenseEndsNothing() {
        val any = Random(75)
        val packages = instrumentation.targetContext.packageManager
        val own = instrumentation.targetContext.packageName
        val rights = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
        val nonsense = listOf("", "x", "%", "%zz", "%E0%A4%A", "%00", "\uD800", "\uDC00", "\uD83D\uDE00", "-1", "1e999", "99999999999999999999", "0x", "true", ";", "=", "#", "end", "SEL", "intent:#Intent;end", "\n", " ", "$own/.CoverActivity", own, "..", "é")
        val keys = "SBbcdfils".map { "$it.word" } + listOf(
            "action", "category", "type", "identifier", "launchFlags", "package", "component", "sourceBounds", "scheme", "S.browser_fallback_url", "SEL", "Z.word", "", "S.", ".",
        )
        val heads = listOf("intent:", "INTENT:", "intent://", "intent://a/b?c", "intent:%zz", "intent:mailto:a@b.c", "intent:content://a/b", "intent:file:///data", "intent:intent:", "intent:\uD800")
        fun part(depth: Int): String {
            val value = if (any.nextInt(12) == 0 && depth < 3) made(any, heads, depth + 1, ::part) else nonsense.random(any) + if (any.nextBoolean()) nonsense.random(any) else ""
            return if (any.nextInt(10) == 0) nonsense.random(any) else "${keys.random(any)}=$value"
        }
        // Behind each reach a page could try stands one that Android itself would understand.
        val whole = listOf(
            "intent:#Intent;component=$own/com.plainbrowser.app.BrowserActivity;end", "intent://a/#Intent;scheme=https;launchFlags=0x${rights.toString(16)};component=a/.B;end",
            "intent:#Intent;action=a;SEL;component=$own/com.plainbrowser.app.BrowserActivity;end", "intent:#Intent;S.long=${"a".repeat(3_000_000)};end", "intent:" + "#Intent;SEL;".repeat(20_000) + "end",
        )
        var started = 0
        var pages = 0
        for (address in whole + List(MADE) { made(any, heads, 0, ::part) }) {
            val said = address.take(300)
            val intent = try { OutsideIntent.of(address, own) { packages.taker(it) } } catch (thrown: Throwable) { throw AssertionError("ended by $said", thrown) }
            OutsideLinks.fallback(address)?.let { page ->
                pages++
                assertTrue(said, page.startsWith("https:", ignoreCase = true) || page.startsWith("http:", ignoreCase = true))
            }
            if (intent == null) continue
            started++
            assertNull(said, intent.component)
            assertNull(said, intent.selector)
            assertNull(said, intent.clipData)
            assertEquals(said, Intent.FLAG_ACTIVITY_NEW_TASK, intent.flags)
            assertTrue(said, intent.hasCategory(Intent.CATEGORY_BROWSABLE) && intent.`package` != own)
            // What is far too long for a call to Android ends in `openOutside`.
            if (address.length < 100_000) packages.resolved(intent)?.let { assertTrue("$said leads to ${it.name}", it.exported && it.packageName != own) }
        }
        note("${whole.size + MADE} intents were made: $started may be started, $pages name a page")
        assertTrue("the made ones are not all refused: $started, $pages", started > MADE / 20 && pages > MADE / 100)
    }

    private fun made(any: Random, heads: List<String>, depth: Int, part: (Int) -> String) =
        heads.random(any) + (if (any.nextInt(8) == 0) "" else "#Intent;") + List(any.nextInt(6)) { part(depth) }.joinToString(";") + if (any.nextInt(5) == 0) "" else ";S.browser_fallback_url=${listOf("https%3A%2F%2Fb.com", "file%3A%2F%2F%2Fa", "%zz").random(any)};end"

    private fun PackageManager.resolved(intent: Intent) = resolveActivity(intent, ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))?.activityInfo

    /** As the shell asks. What is far too long for a call to Android comes back as its exception. */
    private fun PackageManager.taker(intent: Intent) = try { resolved(intent)?.packageName } catch (_: RuntimeException) { null }

    private companion object { const val MADE = 5_000 }
}
