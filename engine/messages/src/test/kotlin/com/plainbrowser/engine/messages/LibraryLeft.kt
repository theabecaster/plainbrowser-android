package com.plainbrowser.engine.messages

import java.lang.reflect.Field
import java.net.InetSocketAddress
import java.util.IdentityHashMap

/**
 * What the HTTP library still has. Threads alone do not say it: the runner of its small tasks belongs to the whole process, waits for the clients of all
 * tests, and bears the name of the task that it did last.
 */
internal object LibraryLeft {
    private const val RUNNER = "okhttp3.internal.concurrent.TaskRunner"

    /** The threads of clients, with where they stand. */
    fun threads(): Map<Thread, String> = Thread.getAllStackTraces()
        .filter { (thread, stack) -> "OkHttp" in thread.name && "TaskRunner" !in thread.name && stack.none { it.className.startsWith(RUNNER) } }
        .mapValues { (thread, stack) -> "${thread.name} ${thread.state} ${stack.take(12).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}" }}" }

    /** Each connection that a client has not let go, with the port of its server. The library looks after them by a task for each client. */
    fun connections(): Map<Any, Int> {
        val runner = checkNotNull(Class.forName(RUNNER).getField("INSTANCE").get(null))
        val tasks = (runner.says("activeQueues") as List<*>).flatMap { checkNotNull(it).says("getScheduledTasks") as List<*> }
        return IdentityHashMap(tasks.filterNotNull().flatMap { task ->
            val pool = task.javaClass.declaredFields.firstOrNull { it.type.simpleName == "RealConnectionPool" }?.read(task) ?: return@flatMap emptyList()
            (pool.javaClass.getDeclaredField("connections").read(pool) as Iterable<*>).filterNotNull().map { it to (it.says("route").says("socketAddress") as InetSocketAddress).port }
        }.toMap())
    }

    private fun Any.says(method: String): Any = checkNotNull(javaClass.getMethod(method).invoke(this))
    private fun Field.read(from: Any): Any? { isAccessible = true; return get(from) }
}
