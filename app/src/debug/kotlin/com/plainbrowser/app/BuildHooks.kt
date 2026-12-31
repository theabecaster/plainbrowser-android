package com.plainbrowser.app

import android.content.Context
import com.plainbrowser.core.browsercore.LaunchArguments
import com.plainbrowser.core.browsercore.LaunchOptions
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.ui.designsystem.GlassForTests
import com.plainbrowser.ui.designsystem.Haptics

/** Debug takes every argument: what stands behind most of them is in this source set. */
internal val acceptedArguments: Map<String, Int>? = null

/** The network log is the traffic build's alone. */
@Suppress("UNUSED_PARAMETER") internal fun startBuildLogs(context: Context, given: LaunchOptions) = Unit

/** The moments that UI tests wait for, counted in the marker's value: ` ev:pageLoaded=2;postView=1`. */
internal fun startBuildProbes(context: Context) {
    if (TestLaunch.options.has("-PlainOpaqueMaterial")) GlassForTests.set(isOpaque = true)
    if (TestLaunch.options.has("-PlainHapticLog")) logHaptics()
    Probes.set("plainArguments", LaunchArguments.write(TestLaunch.options.arguments))
    val events = sortedMapOf<String, Int>()
    IsolationMarker.extra = { " ev:" + events.entries.joinToString(";") { "${it.key}=${it.value}" } }
    val services = (context.applicationContext as PlainApplication).services
    TestIsolation.noted = { event ->
        // What a command from another app has made: that app's test sees no tab.
        if (event.startsWith("command ")) Probes.set("plainAddresses", services.windows.store.let { store -> store.windows.flatMap { it.tabIDs }.joinToString(" ") { "${store.tabs.getValue(it).url}" } })
        events.merge(event, 1, Int::plus)
        IsolationMarker.update()
    }
}

/** The iPhone's log: `"<count> <kind>,<kind>"`, the last 8 that passed the gate, oldest first. The count tells of a new one. Not whether the motor moved. */
private fun logHaptics() {
    var count = 0
    var last = emptyList<String>()
    fun show() = Probes.set("plainHapticLog", "$count " + last.joinToString(","))
    show()
    Haptics.record { kind ->
        count++
        last = (last + kind.word).takeLast(8)
        show()
    }
}
