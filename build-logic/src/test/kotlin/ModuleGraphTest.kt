import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ModuleGraphTest {
    @Test fun theOrderIsFixedAndAModuleNamesNeitherItselfNorOneTwice() = assertEquals(
        """
        {
         ":app": {"dir": "app", "kind": "app", "uses": [":core:a", ":core:b"]},
         ":core:a": {"dir": "core/a", "kind": "jvm", "uses": []}
        }

        """.trimIndent(),
        graphJson(listOf(":core:a\tcore/a\tjvm\t", ":app\tapp\tapp\t:core:b,:core:a,:app,:core:b")),
    )
}
