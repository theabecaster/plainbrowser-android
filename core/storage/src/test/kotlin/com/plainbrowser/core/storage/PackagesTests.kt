package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PackageCarrier
import com.plainbrowser.core.browsercore.PackageCode
import com.plainbrowser.core.browsercore.PackageCodes
import com.plainbrowser.core.browsercore.TextPlace
import com.plainbrowser.core.browsercore.packageReceivedKeep
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

internal const val PACKAGE_KEY = "1Z999AA10123456784"
private const val WRITTEN = "1Z 999 AA1 01 2345 6784"
private const val SHOP = "https://shop.example/order/1"

internal fun packageCode(key: String, carrier: PackageCarrier = PackageCarrier.UPS, written: String = key) =
    PackageCode(TextPlace(0, written.length), written, key, carrier, isStrong = true)

internal suspend fun AppDatabase.packageNames() = packages().map { it.name }

/** iOS's `PackagesStoreTests`, and of its `PackageSyncTests` what the store does: which changes it marks. */
class PackagesTests {
    private suspend fun AppDatabase.saveAs(key: String, name: String = key, date: Instant = t0) = savePackage(packageCode(key), name, "UPS", date = date)

    @Test fun savingIsOneRowPerKeyAndSavingAgainRenames() = inMemory { database ->
        val shoes = database.savePackage(packageCode(PACKAGE_KEY, written = WRITTEN), " Shoes\u200B\n", "UPS", SHOP, "Order 1", t0)
        assertEquals(SavedPackage(shoes.id, PACKAGE_KEY, WRITTEN, PackageCarrier.UPS, "Shoes", t0, null, SHOP, "Order 1"), shoes)
        val again = database.savePackage(packageCode(PACKAGE_KEY), "Boots", "UPS", "https://other.example/", "Other", t0 + 9.seconds)
        assertEquals(shoes.copy(name = "Boots"), again, "all else stays as it was first seen")
        assertEquals(again, database.savePackage(packageCode(PACKAGE_KEY), "  ", "UPS"), "no name keeps the one it has")
        assertEquals(listOf(again), database.packages())
        assertEquals("USPS", database.savePackage(packageCode("RB123456785US", PackageCarrier.USPS), " \n", "USPS").name)
    }

    /** What a person types goes in as [PackageCodes.typed] reads it, also a code that no rule knows. */
    @Test fun aTypedCodeIsSavedByItsKey() = inMemory { database ->
        val typed = listOf("9865 7878 8855", "8055241380ABCDEF123456", "9400111201080805483017").map { PackageCodes.typed(it)!! }
        for (one in typed) database.savePackage(one, one.key, "Package")
        val saved = database.packages().associate { it.key to it.carrier }
        val expected = mapOf("986578788855" to PackageCarrier.FEDEX, "8055241380ABCDEF123456" to PackageCarrier.ESTAFETA, "9400111201080805483017" to PackageCarrier.OTHER)
        assertEquals(expected, saved)
    }

    @Test fun onTheirWayFirstThenReceived() = inMemory { database ->
        val (a, b) = listOf("A", "B", "C", "D").mapIndexed { index, name -> database.saveAs(name, date = t0 + index.seconds) }
        assertEquals(listOf("D", "C", "B", "A"), database.packageNames())
        database.setPackageReceived(b.id, t0 + 10.seconds)
        database.setPackageReceived(a.id, t0 + 20.seconds)
        assertEquals(listOf("D" to false, "C" to false, "A" to true, "B" to true), database.packages().map { it.name to it.isReceived })
        assertEquals(listOf("D", "C", "A"), database.packages(limit = 3).map { it.name })
        assertEquals(emptyList<SavedPackage>(), database.packages(limit = -1))
        database.setPackageReceived(a.id, null)
        assertEquals(listOf("D" to false, "C" to false, "A" to false, "B" to true), database.packages().map { it.name to it.isReceived })
    }

    @Test fun renameRemoveAndPrune() = inMemory { database ->
        val (a, b, c) = listOf("A", "B", "C").map { database.saveAs(it) }
        database.renamePackage(a.id, "\tLamp ")
        database.renamePackage(a.id, "   ")
        assertEquals(setOf("Lamp", "B", "C"), database.packageNames().toSet())
        val limit = t0 - FixedChoices.packageReceivedKeep
        database.setPackageReceived(a.id, limit - 1.milliseconds)
        database.setPackageReceived(b.id, limit)
        database.pruneReceivedPackages(limit)
        assertEquals(setOf("B", "C"), database.packageNames().toSet(), "one on its way never goes, however old")
        database.removePackage(c.id)
        assertEquals(listOf("B"), database.packageNames())
    }

    /** Every change marks its package once for the sync, a pruned one too: without that mark it would come back from another phone. */
    @Test fun eachChangeMarksItsPackageForTheSync() = inMemory { database ->
        suspend fun marks(change: suspend () -> Unit): List<String> {
            database.writer.write { it.execute("DELETE FROM syncOutbox") }
            change()
            return database.writer.read { it.texts("SELECT kind || ' ' || key FROM syncOutbox ORDER BY key") }
        }
        assertEquals(emptyList<String>(), marks { database.saveAs("OLD") }, "nothing syncs yet")
        database.syncFlags.isTracking = true
        val mark = listOf("package $PACKAGE_KEY")
        assertEquals(mark, marks { database.saveAs(PACKAGE_KEY, "Shoes") })
        val id = database.packages().first { it.key == PACKAGE_KEY }.id
        assertEquals(emptyList<String>(), marks { database.saveAs(PACKAGE_KEY, "Shoes") }, "nothing changed")
        assertEquals(mark, marks { database.saveAs(PACKAGE_KEY, "Boots") })
        assertEquals(mark, marks { database.renamePackage(id, "Hat") })
        assertEquals(mark, marks { database.setPackageReceived(id, t0) })
        assertEquals(mark, marks { database.setPackageReceived(id, null) })
        assertEquals(emptyList<String>(), marks { database.pruneReceivedPackages(t0 + 1.seconds) })
        database.setPackageReceived(id, t0)
        assertEquals(mark, marks { database.pruneReceivedPackages(t0 + 1.seconds) })
        assertEquals(listOf("package OLD"), marks { database.removePackage(database.packages().single().id) })
    }

    /** Only a read of the list deletes them (docs/plan/04, D15). */
    @Test fun theDailyPassAndAClearLeavePackages() = inMemory { database ->
        database.setPackageReceived(database.saveAs("A").id, t0 - 400.days)
        val _ = database.runDailyMaintenanceIfDue { t0 }
        database.clearBrowsingData(null)
        assertEquals(listOf("A"), database.packageNames())
    }
}
