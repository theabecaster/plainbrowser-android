// Portions of this file are adapted from GRDB.swift 7.12 (`GRDB/Core/Statement.swift`, `StatementArguments` and its
// `extractBindings`) by way of Plain for iOS, under the MIT license:
//
// Copyright (C) 2015-2025 Gwendal Roué
//
// Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated
// documentation files (the "Software"), to deal in the Software without restriction, including without limitation the
// rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit
// persons to whom the Software is furnished to do so, subject to the following conditions:
//
// The above copyright notice and this permission notice shall be included in all copies or substantial portions of the
// Software.
//
// THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE
// WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR
// COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR
// OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.

package com.plainbrowser.core.sqlite

/**
 * The values for a statement's parameters: positional ones, used from front to back, and named ones, their keys without
 * `:`, `@` or `$`. A named parameter takes its named value, else the next positional one; `?` takes the next positional.
 */
class StatementArguments private constructor(val values: List<DatabaseValue>, val namedValues: Map<String, DatabaseValue>) {
    val isEmpty: Boolean get() = values.isEmpty() && namedValues.isEmpty()

    /** Positional values one after the other, and both sides' names. A name on both sides is a fault. */
    operator fun plus(other: StatementArguments): StatementArguments {
        other.namedValues.keys.forEach { require(it !in namedValues) { "already defined statement argument: $it" } }
        return StatementArguments(values + other.values, namedValues + other.namedValues)
    }

    /** One value for each parameter, and how many positional values that took. */
    internal class Bindings(val values: List<DatabaseValue>, val used: Int)

    /**
     * [names]: each parameter's name without its first character, null for `?`. Positional values before [from] were used
     * by earlier statements. Values left over are an error unless [allowsRemaining].
     */
    internal fun bindings(names: List<String?>, sql: String, from: Int = 0, allowsRemaining: Boolean = false): Bindings {
        if (namedValues.isEmpty() && from == 0 && values.size == names.size) return Bindings(values, values.size)
        val count = values.size - from
        var next = from
        val bound = names.map { name ->
            name?.let { namedValues[it] } ?: values.getOrNull(next)?.also { next++ } ?: throw DatabaseException(
                ResultCode.MISUSE,
                if (name != null) "missing statement argument: $name" else "wrong number of statement arguments: $count",
                sql,
            )
        }
        if (!allowsRemaining && next < values.size) {
            throw DatabaseException(ResultCode.MISUSE, "wrong number of statement arguments: $count", sql)
        }
        return Bindings(bound, next - from)
    }

    companion object {
        val none = StatementArguments(emptyList(), emptyMap())

        fun of(values: List<Any?>) = StatementArguments(values.map(DatabaseValue::of), emptyMap())

        fun named(vararg values: Pair<String, Any?>) =
            StatementArguments(emptyList(), values.associate { (name, value) -> name to DatabaseValue.of(value) })
    }
}

/** Positional arguments. */
fun arguments(vararg values: Any?): StatementArguments =
    if (values.isEmpty()) StatementArguments.none else StatementArguments.of(values.asList())
