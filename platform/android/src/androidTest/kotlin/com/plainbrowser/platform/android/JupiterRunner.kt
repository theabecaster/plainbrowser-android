package com.plainbrowser.platform.android

import org.junit.platform.engine.TestExecutionResult
import org.junit.platform.engine.discovery.DiscoverySelectors.selectClass
import org.junit.platform.engine.support.descriptor.ClassSource
import org.junit.platform.engine.support.descriptor.MethodSource
import org.junit.platform.launcher.LauncherDiscoveryRequest
import org.junit.platform.launcher.TagFilter
import org.junit.platform.launcher.TestExecutionListener
import org.junit.platform.launcher.TestIdentifier
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder
import org.junit.platform.launcher.core.LauncherFactory
import org.junit.runner.Description
import org.junit.runner.Runner
import org.junit.runner.notification.Failure
import org.junit.runner.notification.RunNotifier

/**
 * Runs the tests of a JVM module on the phone. They are JUnit 5's, and Android's test runner knows JUnit 4 alone.
 *
 * A module that lends its tests brings `device-tests.txt`, the list of their classes. The tag `host` keeps a test off the
 * phone: it needs something that only the host's library or the JDK has.
 */
class JupiterRunner(private val suite: Class<*>) : Runner() {
    private val request: LauncherDiscoveryRequest = LauncherDiscoveryRequestBuilder.request()
        .selectors(names().map { selectClass(it) })
        .filters(TagFilter.excludeTags("host"))
        // A lost wakeup would hang for good. On a thread of its own: a blocking wait cannot always be interrupted.
        .configurationParameter("junit.jupiter.execution.timeout.default", "60 s")
        .configurationParameter("junit.jupiter.execution.timeout.thread.mode.default", "separate_thread")
        .build()

    private fun names() = checkNotNull(suite.classLoader!!.getResourceAsStream("device-tests.txt")) { "no list of tests" }
        .bufferedReader().readLines().filter { it.isNotBlank() }

    // The tests of a class with parameters are only known as they run.
    override fun getDescription(): Description = Description.createSuiteDescription(suite)

    override fun run(notifier: RunNotifier) = LauncherFactory.create().execute(
        request,
        object : TestExecutionListener {
            override fun executionStarted(test: TestIdentifier) {
                if (test.isTest) notifier.fireTestStarted(describe(test))
            }

            override fun executionSkipped(test: TestIdentifier, reason: String) = notifier.fireTestIgnored(describe(test))

            override fun executionFinished(test: TestIdentifier, result: TestExecutionResult) {
                val description = describe(test)
                val error = result.throwable.orElse(null)
                when (result.status) {
                    TestExecutionResult.Status.SUCCESSFUL -> Unit
                    // Also of a container: a class that could not be made has run no test that would tell.
                    TestExecutionResult.Status.FAILED -> notifier.fireTestFailure(Failure(description, error))
                    TestExecutionResult.Status.ABORTED -> notifier.fireTestAssumptionFailed(Failure(description, error))
                }
                if (test.isTest) notifier.fireTestFinished(description)
            }
        },
    )

    private fun describe(test: TestIdentifier): Description = when (val source = test.source.orElse(null)) {
        is MethodSource -> Description.createTestDescription(
            source.className, if (test.displayName.startsWith(source.methodName)) source.methodName else "${source.methodName}${test.displayName}",
        )
        is ClassSource -> Description.createTestDescription(source.className, test.displayName)
        else -> Description.createTestDescription(suite.name, test.displayName)
    }
}
