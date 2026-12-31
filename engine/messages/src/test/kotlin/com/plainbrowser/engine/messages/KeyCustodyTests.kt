package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.KeyReach
import com.plainbrowser.core.browsercore.joinedAccountKeyReach
import com.plainbrowser.core.messagescore.AccountKey
import com.plainbrowser.core.messagescore.Bytes32
import com.plainbrowser.core.messagescore.DeviceKey
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.PrekeyPrivate
import com.plainbrowser.core.messagescore.Secret
import com.plainbrowser.core.storage.KeyLosses
import com.plainbrowser.core.storage.KeyRefusal.Reason
import com.plainbrowser.core.storage.SealedSecrets
import com.plainbrowser.core.storage.SecretRead
import com.plainbrowser.core.storage.SecretsUnavailable
import com.plainbrowser.core.storage.StandInKeys
import com.plainbrowser.engine.messages.KeyCustody.Backup
import com.plainbrowser.engine.messages.SecretItem.Origin
import java.io.File
import java.io.IOException
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.Continuation
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** Block Store for the JVM. It outlives a reinstall. */
internal class StandInBackup(val there: MutableMap<String, ByteArray> = LinkedHashMap()) : KeyBackup {
    val inCloud = HashSet<String>()
    var isEncrypted = true
    var isDown = false
    var calls = 0
    var before: suspend () -> Unit = {}

    /** Google's own work goes on when nobody waits for it: a store or a delete ends when this does. */
    var held: CompletableDeferred<Unit>? = null

    /** Those that no delete takes away. */
    val stuck = HashSet<String>()
    var submitted = CompletableDeferred<Unit>()

    /** Runs when the contents of an answer are looked at as a whole, which is when they are cleared. */
    var clearing: () -> Unit = {}

    /** Runs when an answer is read and on its way. */
    var answered: suspend (Map<String, ByteArray>) -> Unit = {}
    private val google = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private suspend fun change(work: () -> Unit) {
        val hold = held
        submitted.complete(Unit)
        google.async { hold?.await(); work() }.await()
    }

    private suspend fun asked() {
        calls += 1
        before()
        if (isDown) throw BackupUnavailable()
    }

    override suspend fun entries(): Map<String, ByteArray> {
        asked()
        val answer = object : LinkedHashMap<String, ByteArray>(there.mapValues { it.value.clone() }) {
            override val values: MutableCollection<ByteArray> get() = super.values.also { clearing() }
        }
        answered(answer)
        return answer
    }
    override suspend fun isCloudEncrypted(): Boolean { asked(); return isEncrypted }
    override suspend fun store(name: String, content: ByteArray, toCloud: Boolean) {
        asked()
        // As Google's: the array is read when it gets to it.
        change {
            there[name] = content.clone()
            if (toCloud) inCloud += name else inCloud -= name
        }
    }
    override suspend fun delete(name: String) {
        asked()
        if (name in stuck) throw BackupUnavailable()
        change { there -= name; inCloud -= name }
    }
}

/** The rules for the keys of an account and a device (docs/plan/04, D3; 05, 2.3 and 2.24). */
class KeyCustodyTests {
    @TempDir lateinit var temporary: File
    private var count = 0

    private inner class Handset(val folder: File, val keys: StandInKeys = StandInKeys(), val backup: StandInBackup = StandInBackup(), val reach: KeyReach = FixedChoices.joinedAccountKeyReach) {
        var look: () -> Unit = {}
        val files get() = folder.resolve("Keys")
        fun names() = files.list().orEmpty().toSet()
        fun start(wait: Duration = 10.seconds) = KeyCustody(SealedSecrets("plain.messages", keys, KeyLosses { folder }) { look(); files }, backup, reach, wait)

        fun copy() = Handset(
            temporary.resolve("moment-${count++}").also { folder.copyRecursively(it) },
            StandInKeys().also { it.there += keys.there; it.whileLocked += keys.whileLocked },
            StandInBackup(LinkedHashMap(backup.there)).also { it.inCloud += backup.inCloud }, reach,
        )

        /** The phone as a death before each look at the disk, the Keystore or Block Store leaves it, and as [work] leaves it. */
        suspend fun moments(work: suspend (KeyCustody) -> Unit): List<Handset> {
            val moments = ArrayList<Handset>()
            look = { moments += copy() }
            keys.before = { moments += copy() }
            backup.before = { moments += copy() }
            try { work(start()) } finally {
                look = {}
                keys.before = {}
                backup.before = {}
            }
            return moments + copy()
        }
    }

    private fun test(work: suspend () -> Unit) = runBlocking { work() }
    private fun handset(reach: KeyReach = FixedChoices.joinedAccountKeyReach) = Handset(temporary.resolve("phone-${count++}").also { it.mkdirs() }, reach = reach)
    private fun <T> SecretRead<T>.said(): Any? = if (this is SecretRead.Present) value.let { if (it is AccountKey) it.publicKey else if (it is DeviceKey) it.publicKey else it } else this

    private class Lease : SessionLease {
        @Volatile var isOver = false
        override fun check() { if (isOver) throw StoreRetired() }
    }

    private val on = Lease()
    private val me = ID16(1u, 1u)
    private val other = ID16(2u, 2u)

    // The names

    @Test fun everyNameIsReadBackAndNoneIsShown() {
        val (a, b) = AccountKey().publicKey to AccountKey().publicKey
        val items = listOf(
            SecretItem.DeviceKey, SecretItem.Session, SecretItem.PushSecret, SecretItem.CountdownTagKey, SecretItem.EndedSession, SecretItem.Prekey(me), SecretItem.SignOutToken(me),
            SecretItem.ResetProof(true, me, 1_700_000_000_000uL, other), SecretItem.ResetProof(false, me, ULong.MAX_VALUE, other), SecretItem.Account(Origin.Made, me, a),
            SecretItem.Account(Origin.Made, me, a, b), SecretItem.Account(Origin.Joined, me, a), SecretItem.Account(Origin.Pending, me, a, b),
            SecretItem.OwedRemoval(me, null), SecretItem.OwedRemoval(me, a), SecretItem.OwedJoinedRemoval(me, a), SecretItem.Account(Origin.Pending, me, a),
        )
        for (item in items) {
            assertEquals(item, SecretItem.named(item.name))
            assertEquals(item::class, SecretItem.named(item.name)!!::class)
            assertFalse(me.hex in item.toString() || a.hex in item.toString())
            for (wrong in listOf("${item.name}.x", item.name.uppercase(), item.name.dropLast(1), "x${item.name}")) assertEquals(null, SecretItem.named(wrong), "${item.name.substringBefore('.')} changed")
        }
        assertEquals(items.size, items.map { it.name }.toSet().size)
        assertEquals(null, SecretItem.named("local-account-key.${me.hex}.${a.hex}.${b.hex}"))
    }

    // This device

    @Test fun aNewDeviceKeyIsStoredAgainAfterADeathAndTheLostOneStaysUntilTheServersYes() = test {
        val phone = handset()
        val account = AccountKey()
        phone.start().storeMade(me, account)
        phone.start().storeDeviceKey(DeviceKey(), on)
        phone.keys.there.keys.removeIf { ".device." in it }
        val first = phone.start()
        assertEquals(SecretRead.Unavailable, first.deviceKey(isExpected = true))
        assertTrue(runCatching { first.storeDeviceKey(DeviceKey(), on) }.exceptionOrNull() is SecretsUnavailable, "the first start changes nothing")
        assertEquals(SecretRead.Lost, phone.start().deviceKey(isExpected = true))
        val next = DeviceKey()
        for (moment in phone.moments { it.storeDeviceKey(next, on) }) {
            val said = moment.start().deviceKey(isExpected = false).said()
            assertTrue(said == next.publicKey || said == SecretRead.Absent, "$said")
            val again = if (said == next.publicKey) next else DeviceKey()
            moment.start().storeDeviceKey(again, on)
            assertEquals(again.publicKey, moment.start().deviceKey(isExpected = true).said())
            assertTrue("device-key.lost1" in moment.names())
            // Without the account's key it is not known who took the device in.
            moment.start().enrolled(me, AccountKey().publicKey)
            assertTrue("device-key.lost1" in moment.names())
            moment.start().enrolled(me, account.publicKey)
            assertFalse("device-key.lost1" in moment.names())
            assertEquals(again.publicKey, moment.start().deviceKey(isExpected = true).said())
        }
    }

    /** The store it belonged to was damaged, and a new device enrolls. */
    @Test fun aDeviceKeyThatOpensIsReplacedByANewOne() = test {
        val phone = handset()
        val (old, new) = DeviceKey() to DeviceKey()
        phone.start().storeDeviceKey(old, on)
        for (moment in phone.moments { it.storeDeviceKey(new, on) }) {
            assertTrue(moment.start().deviceKey(isExpected = true).said() in setOf(old.publicKey, new.publicKey), "at no moment is there none")
            moment.start().storeDeviceKey(new, on)
            assertEquals(new.publicKey, moment.start().deviceKey(isExpected = true).said())
        }
    }

    @Test fun aPrekeyUnderAnotherNameIsNone() = test {
        val phone = handset()
        val prekey = PrekeyPrivate()
        phone.start().storePrekey(prekey, on)
        assertEquals(prekey.prekeyID, (phone.start().prekey(prekey.prekeyID, true) as SecretRead.Present).value.prekeyID)
        // Whole and right in every other way.
        phone.start().run { val _ = runCatching { write(SecretItem.Prekey(me), Secret.random(), on) }.also { assertTrue(it.exceptionOrNull() is IllegalArgumentException) } }
        SealedSecrets("plain.messages", phone.keys, KeyLosses { phone.folder }) { phone.files }.write(SecretItem.Prekey(me).name, SecretItem.Prekey(me).kind, ByteArray(32))
        assertEquals(SecretRead.Unavailable, phone.start().prekey(me, true))
    }

    @Test fun aTokenTakesThePlaceOfOneThatDoesNotOpen() = test {
        val phone = handset()
        phone.start().write(SecretItem.Session, Secret.random(), on)
        phone.files.resolve("session").writeBytes(ByteArray(9))
        val token = Secret.random()
        phone.start().write(SecretItem.Session, token, on)
        val read = (phone.start().read(SecretItem.Session, true) as SecretRead.Present).value
        assertTrue(token.read { wanted -> read.read { it.contentEquals(wanted) } })
    }

    // An account's keys

    @Test fun twoKeysOfOneAccountStandBesideEachOther() = test {
        val phone = handset()
        val (made, joined, foreign) = Triple(AccountKey(), AccountKey(), AccountKey())
        phone.start().storeMade(me, made)
        phone.start().storeJoined(me, joined, on)
        phone.start().storeMade(other, foreign)
        assertEquals(made.publicKey, phone.start().accountKey(me, made.publicKey, true).said())
        assertEquals(joined.publicKey, phone.start().accountKey(me, joined.publicKey, true).said())
        assertEquals(SecretRead.Absent, phone.start().accountKey(me, foreign.publicKey, false).said(), "the key of another account")
        assertEquals(listOf(Origin.Made, Origin.Joined), phone.start().accountKeys(me).map { it.origin })
    }

    @Test fun anExpectedKeyWithoutAFileIsLostAtTheSecondStart() = test {
        val phone = handset()
        val key = AccountKey().publicKey
        assertEquals(SecretRead.Unavailable, phone.start().accountKey(me, key, true))
        assertEquals(SecretRead.Lost, phone.start().accountKey(me, key, true))
        assertEquals(SecretRead.Absent, phone.start().accountKey(me, key, false))
    }

    @Test fun aKeyMadeHereStaysOneWhenAScanBringsItAgain() = test {
        val phone = handset()
        val key = AccountKey()
        phone.start().storeMade(me, key)
        phone.start().storeJoined(me, key, on)
        assertEquals(listOf(Origin.Made), phone.start().accountKeys(me).map { it.origin })
        // It is lost, and the scan brings it.
        phone.keys.there.clear()
        repeat(2) { val _ = phone.start().accountKey(me, key.publicKey, true) }
        phone.start().storeJoined(me, key, on)
        assertEquals(key.publicKey, phone.start().accountKey(me, key.publicKey, true).said())
    }

    @Test fun aLostKeyThatAScanBroughtAgainServesAtOnce() = test {
        val phone = handset()
        val key = AccountKey()
        phone.start().storeMade(me, key)
        phone.keys.refusals["plain.messages.account.1"] = Reason.Gone
        // The first start has seen the loss of the old one, and the new one is there already.
        assertEquals(SecretRead.Unavailable, phone.start().accountKey(me, key.publicKey, true))
        phone.start().storeJoined(me, key, on)
        assertEquals(key.publicKey, phone.start().accountKey(me, key.publicKey, true).said())
    }

    @Test fun aStartFreshKeyIsTheAccountsWhenItsListIsAndNotBefore() = test {
        val phone = handset()
        val (old, new) = AccountKey() to AccountKey()
        phone.start().storeMade(me, old)
        phone.start().storePending(me, new, old.publicKey)
        phone.start().promote(me, old.publicKey)
        assertEquals(listOf(Origin.Made, Origin.Pending), phone.start().accountKeys(me).map { it.origin }, "the server has not said yes")
        assertEquals(Backup.StaysHere, phone.start().backUp(me, new.publicKey) { new.publicKey })
        for (moment in phone.moments { it.promote(me, new.publicKey) }) {
            assertEquals(new.publicKey, moment.start().accountKey(me, new.publicKey, true).said(), "at no moment is it gone")
            moment.start().promote(me, new.publicKey)
            val keys = moment.start().accountKeys(me)
            assertEquals(setOf(Origin.Made), keys.map { it.origin }.toSet())
            assertEquals(old.publicKey, keys.single { it.key == new.publicKey }.replaces)
            assertEquals(old.publicKey, moment.start().accountKey(me, old.publicKey, true).said())
        }
    }

    @Test fun onlyTheKeyThatReplacedItRetiresAnother() = test {
        val phone = handset()
        val (old, new, joined) = Triple(AccountKey(), AccountKey(), AccountKey())
        phone.start().storeMade(me, old)
        assertEquals(Backup.Kept, phone.start().backUp(me, old.publicKey) { old.publicKey })
        phone.start().storeJoined(me, joined, on)
        phone.start().retireReplaced(me, joined.publicKey)
        assertEquals(old.publicKey, phone.start().accountKey(me, old.publicKey, true).said(), "a list alone retires nothing")
        phone.start().storePending(me, new, old.publicKey)
        phone.start().retireReplaced(me, new.publicKey)
        assertEquals(old.publicKey, phone.start().accountKey(me, old.publicKey, true).said(), "nor does one that waits")
        phone.start().promote(me, new.publicKey)
        phone.keys.refusals["plain.messages.account.1"] = Reason.NotNow
        phone.start().retireReplaced(me, new.publicKey)
        phone.keys.refusals.clear()
        assertEquals(old.publicKey, phone.start().accountKey(me, old.publicKey, true).said(), "nor one that does not open")
        for (moment in phone.moments { it.retireReplaced(me, new.publicKey) }) {
            moment.start().retireReplaced(me, new.publicKey)
            assertEquals(SecretRead.Absent, moment.start().accountKey(me, old.publicKey, false))
            assertEquals(0, moment.backup.there.size)
            assertEquals(new.publicKey, moment.start().accountKey(me, new.publicKey, true).said())
            assertEquals(joined.publicKey, moment.start().accountKey(me, joined.publicKey, true).said())
        }
    }

    @Test fun aPromotionThatDiedLeavesNoCopyOfAKeyThatWasReplaced() = test {
        val phone = handset()
        val (first, second, third) = Triple(AccountKey(), AccountKey(), AccountKey())
        phone.start().storeMade(me, first)
        phone.start().storePending(me, second, first.publicKey)
        for (moment in phone.moments { it.promote(me, second.publicKey) }) {
            moment.start().promote(me, second.publicKey)
            // As the death left it: beside the made one stands the one that waited.
            moment.start().storePending(me, second, first.publicKey)
            moment.start().storePending(me, third, second.publicKey)
            moment.start().promote(me, third.publicKey)
            val unrelated = AccountKey()
            moment.start().storePending(me, unrelated, third.publicKey)
            moment.start().retireReplaced(me, third.publicKey)
            val left = moment.start().accountKeys(me).map { it.key }
            assertFalse(second.publicKey in left)
            assertTrue(third.publicKey in left && unrelated.publicKey in left)
        }
    }

    @Test fun aKeyThatNamesItselfAsReplacedStays() = test {
        val phone = handset()
        val key = AccountKey()
        // As the iPhone says "not known which one".
        phone.start().storePending(other, key, key.publicKey)
        assertEquals(null, phone.start().accountKeys(other).single().replaces)
        phone.start().promote(other, key.publicKey)
        phone.start().retireReplaced(other, key.publicKey)
        assertEquals(key.publicKey, phone.start().accountKey(other, key.publicKey, true).said())
        // Whatever wrote it.
        val item = SecretItem.Account(Origin.Made, me, key.publicKey, key.publicKey)
        SealedSecrets("plain.messages", phone.keys, KeyLosses { phone.folder }) { phone.files }.write(item.name, item.kind, key.readSeed { it.clone() })
        assertEquals(Backup.Kept, phone.start().backUp(me, key.publicKey) { key.publicKey })
        phone.start().retireReplaced(me, key.publicKey)
        assertEquals(key.publicKey, phone.start().accountKey(me, key.publicKey, true).said())
        assertEquals(1, phone.backup.there.size)
        // Two records of one key that say different things say nothing.
        val new = AccountKey()
        for (replaces in listOf(null, key.publicKey)) {
            val one = SecretItem.Account(Origin.Made, me, new.publicKey, replaces)
            SealedSecrets("plain.messages", phone.keys, KeyLosses { phone.folder }) { phone.files }.write(one.name, one.kind, new.readSeed { it.clone() })
        }
        phone.start().retireReplaced(me, new.publicKey)
        assertEquals(key.publicKey, phone.start().accountKey(me, key.publicKey, true).said())
    }

    /** The list it was sent on is not the server's any more, so it is sent again, and nobody knows which one will land. */
    @Test fun aKeyThatIsSentAgainOnAnotherListRetiresNothingWhateverDies() = test {
        val phone = handset()
        val (old, foreign, new) = Triple(AccountKey(), AccountKey(), AccountKey())
        phone.start().storeMade(me, old)
        phone.start().storePending(me, new, old.publicKey)
        val moments = phone.moments { it.storePending(me, new, null) }
        val first = moments.first().start()
        first.promote(me, new.publicKey)
        assertEquals(old.publicKey, first.accountKeys(me).single { it.key == new.publicKey }.replaces, "nothing was written yet")
        val both = moments.filter { moment -> moment.names().count { it.startsWith("pending-") } == 2 }
        assertTrue(both.isNotEmpty())
        // The promotion dies as well, at any step, and goes on at the next start.
        for (moment in both.flatMap { it.moments { again -> again.promote(me, new.publicKey) } }) {
            moment.start().promote(me, new.publicKey)
            moment.start().retireReplaced(me, new.publicKey)
            assertEquals(old.publicKey, moment.start().accountKey(me, old.publicKey, true).said())
        }
        for (moment in both + moments.last()) {
            moment.start().promote(me, new.publicKey)
            assertEquals(null, moment.start().accountKeys(me).single { it.key == new.publicKey }.replaces)
            assertEquals(0, moment.names().count { it.startsWith("pending-") })
            moment.start().retireReplaced(me, new.publicKey)
            assertEquals(old.publicKey, moment.start().accountKey(me, old.publicKey, true).said())
        }
        // The other way round the last word counts as well.
        phone.start().storePending(me, new, foreign.publicKey)
        assertEquals(listOf(foreign.publicKey), phone.start().accountKeys(me).filter { it.origin == Origin.Pending }.map { it.replaces })
    }

    @Test fun aQuestionBesideAPromotionFindsNoKeyMissing() = test {
        val phone = handset()
        val (old, new) = AccountKey() to AccountKey()
        phone.start().storeMade(me, old)
        phone.start().storePending(me, new, old.publicKey)
        // Many lost ones of the same key, which are asked before the one that waits: time enough for a whole promotion, for the files are asked in turn.
        for (n in 1..12) phone.files.resolve("account-key.${me.hex}.${new.publicKey.hex}.${ByteArray(32) { n.toByte() }.let { Bytes32.of(it)!!.hex }}.lost1").writeBytes(ByteArray(3))
        val custody = phone.start()
        runBlocking {
            var promotion: Deferred<Unit>? = null
            phone.look = {
                phone.look = {}
                promotion = async(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { custody.promote(me, new.publicKey) }
            }
            assertEquals(new.publicKey, custody.accountKey(me, new.publicKey, true).said())
            promotion!!.await()
        }
        assertFalse(phone.folder.resolve("key-loss").exists())
        assertEquals(new.publicKey, phone.start().accountKey(me, new.publicKey, true).said())
    }

    // Block Store

    /** Two phones, and what stands in Block Store on both: the first made the key, the second scanned it. */
    @Test fun theCopyOfAKeyThatWasMadeIsNotTheOneOfAScan() = test {
        val key = AccountKey()
        val name = BackupEntry.name(me, key.publicKey)
        fun StandInBackup.origin() = BackupEntry.read(name, there.getValue(name))!!.origin
        for (isMadeFirst in listOf(true, false)) {
            val maker = handset(KeyReach.AlsoByCable)
            val scanner = Handset(temporary.resolve("scanner-$isMadeFirst").also { it.mkdirs() }, backup = maker.backup, reach = KeyReach.AlsoByCable)
            maker.start().storeMade(me, key)
            scanner.start().storeJoined(me, key, on)
            for (phone in if (isMadeFirst) listOf(maker, scanner) else listOf(scanner, maker)) assertEquals(Backup.Kept, phone.start().backUp(me, key.publicKey) { key.publicKey })
            assertEquals(Origin.Made, maker.backup.origin())
            assertEquals(setOf(name), maker.backup.inCloud)
            scanner.start().signOut()
            scanner.start().payCopies()
            assertEquals(setOf(name), maker.backup.inCloud, "$isMadeFirst")
            assertEquals(Origin.Made, maker.backup.origin())
            assertEquals(emptySet<String>(), scanner.names())
        }
    }

    @Test fun ofSeveralFilesOfOneKeyTheOneThatOpensIsCopied() = test {
        for (isScanned in listOf(true, false)) {
            val phone = handset(KeyReach.AlsoByCable)
            val (old, key) = AccountKey() to AccountKey()
            phone.start().storePending(me, key, old.publicKey)
            phone.start().promote(me, key.publicKey)
            phone.keys.there.clear()
            repeat(2) { val _ = phone.start().accountKey(me, key.publicKey, true) }
            if (isScanned) phone.start().storeJoined(me, key, on) else phone.start().storeMade(me, key)
            assertEquals(2, phone.names().size)
            assertEquals(Backup.Kept, phone.start().backUp(me, key.publicKey) { key.publicKey })
            assertEquals(if (isScanned) Origin.Joined else Origin.Made, phone.backup.there.entries.single().let { BackupEntry.read(it.key, it.value)!! }.origin)
        }
    }

    @Test fun oneCopyThatDoesNotGoHoldsNoOtherBack() = test {
        val phone = handset()
        val keys = List(2) { AccountKey() }
        for (key in keys) {
            phone.start().storeMade(me, key)
            assertEquals(Backup.Kept, phone.start().backUp(me, key.publicKey) { key.publicKey })
        }
        phone.backup.stuck += phone.backup.there.keys.first()
        assertTrue(runCatching { phone.start().forgetAccount(me) }.exceptionOrNull() is BackupUnavailable)
        assertEquals(phone.backup.stuck, phone.backup.there.keys)
        assertEquals(setOf("owed-removal.${me.hex}"), phone.names())
        phone.backup.stuck.clear()
        phone.start().tidy()
        assertEquals(0, phone.backup.there.size)
        assertEquals(setOf("owed-removal.${me.hex}"), phone.names(), "until a start finds nothing there")
        phone.start().tidy()
        assertEquals(emptySet<String>(), phone.names())
    }

    /** One set for each answer to OQ-65 (docs/plan/04, E14). (b) is his, and holds; the two others show that the value is the one place of it. */
    @Test fun whereAKeyCameFromDecidesWhetherItGoesToTheNextPhone() = test {
        assertEquals(KeyReach.AlsoByCable, FixedChoices.joinedAccountKeyReach)
        for (reach in KeyReach.entries) for (isEncrypted in listOf(true, false)) {
            val phone = handset(reach)
            phone.backup.isEncrypted = isEncrypted
            val (made, joined) = AccountKey() to AccountKey()
            phone.start().storeMade(me, made)
            phone.start().storeJoined(other, joined, on)
            assertEquals(Backup.Kept, phone.start().backUp(me, made.publicKey) { made.publicKey })
            assertEquals(if (isEncrypted) phone.backup.there.keys else emptySet<String>(), phone.backup.inCloud, "the cloud's copy only when it is encrypted from end to end")
            val madeName = phone.backup.there.keys.single()
            val said = phone.start().backUp(other, joined.publicKey) { joined.publicKey }
            assertEquals(if (reach == KeyReach.ThisPhone) Backup.StaysHere else Backup.Kept, said)
            val joinedName = phone.backup.there.keys.singleOrNull { it != madeName }
            assertEquals(reach != KeyReach.ThisPhone, joinedName != null)
            assertEquals(reach == KeyReach.AlsoEncryptedCloud && isEncrypted, joinedName in phone.backup.inCloud)

            // Reinstalled, or the next phone by cable: another Keystore, no files.
            val next = Handset(temporary.resolve("next-${count++}").also { it.mkdirs() }, backup = phone.backup, reach = reach)
            // Its first start, with nobody signed in.
            next.start().signOut()
            next.start().tidy()
            assertEquals(made.publicKey, next.start().recover(me, made.publicKey, on).said())
            assertEquals(if (reach == KeyReach.ThisPhone) SecretRead.Absent else joined.publicKey, next.start().recover(other, joined.publicKey, on).said())
            assertEquals(listOf(Origin.Made), next.start().accountKeys(me).map { it.origin })
            assertEquals(if (reach == KeyReach.ThisPhone) emptyList() else listOf(Origin.Joined), next.start().accountKeys(other).map { it.origin }, "it is still the key of a scan")

            // Sign Out takes it away everywhere, and nothing brings it back.
            next.start().signOut()
            next.start().payCopies()
            assertEquals(setOf(madeName), phone.backup.there.keys)
            assertEquals(SecretRead.Absent, next.start().recover(other, joined.publicKey, on))
            assertEquals(made.publicKey, next.start().accountKey(me, made.publicKey, true).said())
            next.start().forgetAccount(me)
            assertEquals(0, phone.backup.there.size)
            next.start().tidy()
            assertEquals(emptySet<String>(), next.names())
        }
    }

    @Test fun aCopyFollowsTheScreenLock() = test {
        val phone = handset()
        val key = AccountKey()
        phone.start().storeMade(me, key)
        phone.backup.isEncrypted = false
        suspend fun backUp() = assertEquals(Backup.Kept, phone.start().backUp(me, key.publicKey) { key.publicKey })
        backUp()
        assertEquals(emptySet<String>(), phone.backup.inCloud)
        phone.backup.isEncrypted = true
        backUp()
        assertEquals(phone.backup.there.keys, phone.backup.inCloud)
        val calls = phone.backup.calls
        backUp()
        assertEquals(2, phone.backup.calls - calls, "what stands there is not stored again")
        phone.backup.isEncrypted = false
        backUp()
        assertEquals(emptySet<String>(), phone.backup.inCloud)
    }

    @Test fun onlyTheKeyOfTheCurrentListGoesThere() = test {
        val phone = handset()
        val key = AccountKey()
        phone.start().storeMade(me, key)
        assertEquals(Backup.StaysHere, phone.start().backUp(me, key.publicKey) { AccountKey().publicKey })
        assertEquals(Backup.Waits, phone.start().backUp(me, key.publicKey) { null })
        assertEquals(Backup.Waits, phone.start().backUp(me, AccountKey().publicKey) { key.publicKey }, "this phone does not have it")
        phone.keys.isPhoneUnlocked = false
        assertEquals(Backup.Waits, phone.start().backUp(me, key.publicKey) { key.publicKey })
        phone.keys.isPhoneUnlocked = true
        phone.backup.isDown = true
        assertEquals(Backup.Waits, phone.start().backUp(me, key.publicKey) { key.publicKey })
        assertEquals(0, phone.backup.there.size)
    }

    @Test fun toMakeRoomOnlyAKeyGoesThatIsNotItsAccountsAnyMore() = test {
        val phone = handset()
        val accounts = List(5) { ID16(9u, it.toULong()) }
        val keys = accounts.associateWith { AccountKey() }
        for (account in accounts) phone.start().storeMade(account, keys.getValue(account))
        val heads: MutableMap<ID16, Bytes32?> = accounts.associateWithTo(HashMap()) { keys.getValue(it).publicKey }
        suspend fun backUp(at: Int) = phone.start().backUp(accounts[at], keys.getValue(accounts[at]).publicKey) { heads[it] }
        for (at in 0..3) assertEquals(Backup.Kept, backUp(at))
        val four = phone.backup.there.keys.toSet()
        assertEquals(Backup.NoRoom, backUp(4))
        // Nobody can say what the key of this account is now.
        heads[accounts[1]] = null
        assertEquals(Backup.NoRoom, backUp(4))
        assertEquals(four, phone.backup.there.keys)
        assertEquals(Backup.Kept, backUp(0), "one that is there needs no room")
        heads[accounts[2]] = AccountKey().publicKey
        val moments = phone.moments { assertEquals(Backup.Kept, it.backUp(accounts[4], keys.getValue(accounts[4]).publicKey) { heads[it] }) }
        val gone = BackupEntry.name(accounts[2], keys.getValue(accounts[2]).publicKey)
        assertEquals(four - gone + BackupEntry.name(accounts[4], keys.getValue(accounts[4]).publicKey), phone.backup.there.keys)
        for (moment in moments) assertTrue(moment.backup.there.keys.containsAll(four - gone), "no other one goes at any moment")
    }

    @Test fun anEntryCountsOnlyWhenItIsExactlyTheAccountsKey() = test {
        val key = AccountKey()
        val seed = key.readSeed { it.clone() }
        fun entry(account: ID16 = me, public: Bytes32 = key.publicKey, seed: ByteArray = key.readSeed { it.clone() }, origin: Origin = Origin.Made) = BackupEntry(origin, true, account, public, seed)
        val good = entry()
        val cases = listOf(
            "damaged" to (good.name to good.encoded().copyOf(82)), "a later form" to (good.name to good.encoded().also { it[0] = 2 }), "another name" to ("x" to good.encoded()), "a cloud flag that is none" to (good.name to good.encoded().also { it[2] = 2 }),
            "another account" to entry(account = other).let { it.name to it.encoded() }, "another seed" to entry(seed = ByteArray(32)).let { it.name to it.encoded() },
            "an earlier list's" to AccountKey().let { entry(public = it.publicKey, seed = it.readSeed { seed -> seed.clone() }) }.let { it.name to it.encoded() },
            "a pending one" to entry(origin = Origin.Pending).let { it.name to it.encoded() },
        )
        for ((what, stored) in cases) {
            val phone = handset()
            phone.backup.there += stored
            assertEquals(SecretRead.Absent, phone.start().recover(me, key.publicKey, on), what)
            assertEquals(emptySet<String>(), phone.names(), what)
            assertEquals(1, phone.backup.there.size, "nothing is deleted for it")
        }
        for (reach in KeyReach.entries) {
            val phone = handset(reach)
            entry(origin = Origin.Joined).let { phone.backup.there[it.name] = it.encoded() }
            assertEquals(if (reach == KeyReach.ThisPhone) SecretRead.Absent else key.publicKey, phone.start().recover(me, key.publicKey, on).said(), "one of a scan")
        }
        val phone = handset()
        // The one it replaced, or that replaced it, stands before it.
        AccountKey().let { entry(public = it.publicKey, seed = it.readSeed { seed -> seed.clone() }) }.let { phone.backup.there[it.name] = it.encoded() }
        phone.backup.there[good.name] = good.encoded()
        assertFalse(good.name.contains(me.hex) || good.name.contains(key.publicKey.hex))
        phone.backup.isDown = true
        assertEquals(SecretRead.Unavailable, phone.start().recover(me, key.publicKey, on))
        phone.backup.isDown = false
        phone.keys.isPhoneUnlocked = false
        assertEquals(SecretRead.Unavailable, phone.start().recover(me, key.publicKey, on), "it could not be kept")
        phone.keys.isPhoneUnlocked = true
        for (moment in phone.moments { assertTrue(it.recover(me, key.publicKey, on) is SecretRead.Present) }) {
            assertEquals(key.publicKey, moment.start().recover(me, key.publicKey, on).said())
            assertEquals(key.publicKey, moment.start().accountKey(me, key.publicKey, true).said())
        }
        assertTrue(seed.contentEquals(key.readSeed { it.clone() }))
    }

    @Test fun aKeyThatWasLostHereComesBackFromThere() = test {
        val phone = handset()
        val key = AccountKey()
        phone.start().storeMade(me, key)
        assertEquals(Backup.Kept, phone.start().backUp(me, key.publicKey) { key.publicKey })
        phone.keys.there.clear()
        assertEquals(SecretRead.Unavailable, phone.start().accountKey(me, key.publicKey, true))
        assertEquals(SecretRead.Lost, phone.start().accountKey(me, key.publicKey, true))
        assertEquals(key.publicKey, phone.start().recover(me, key.publicKey, on).said())
        assertEquals(key.publicKey, phone.start().accountKey(me, key.publicKey, true).said())
        assertEquals(2, phone.names().size, "the lost one stays until the server has taken a list")
        phone.start().enrolled(me, key.publicKey)
        assertEquals(1, phone.names().size)
    }

    /** Whoever asked for the copy is gone, Google is not ready yet, and the person signs out. */
    @Test fun aCopyOnItsWayDoesNotOutliveSignOutAndDoesNotHoldItUp() = test {
        val phone = handset(KeyReach.AlsoByCable)
        val key = AccountKey()
        val custody = phone.start()
        custody.storeJoined(me, key, on)
        phone.backup.held = CompletableDeferred()
        runBlocking {
            val copy = async(Dispatchers.Default) { custody.backUp(me, key.publicKey) { key.publicKey } }
            phone.backup.submitted.await()
            copy.cancelAndJoin()
            custody.signOut()
            assertEquals(setOf("owed-joined-removal"), phone.names().map { it.substringBefore('.') }.toSet())
            val pay = async(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { custody.payCopies() }
            assertFalse(pay.isCompleted)
            phone.backup.held!!.complete(Unit)
            pay.await()
        }
        assertEquals(0, phone.backup.there.size)
        phone.start().tidy()
        assertEquals(emptySet<String>(), phone.names())
        assertEquals(emptySet<String>(), phone.keys.there.keys)
    }

    @Test fun aCopyThatComesTooLateIsWholeAndIsOwedUntilItIsGone() = test {
        for (isKept in listOf(true, false)) {
            val phone = handset(KeyReach.AlsoByCable)
            val key = AccountKey()
            val custody = phone.start(50.milliseconds)
            custody.storeMade(me, key)
            phone.backup.held = CompletableDeferred()
            assertEquals(Backup.Waits, custody.backUp(me, key.publicKey) { key.publicKey })
            assertEquals(0, phone.backup.there.size)
            phone.backup.submitted = CompletableDeferred()
            assertEquals(Backup.Waits, custody.backUp(me, key.publicKey) { key.publicKey })
            assertFalse(phone.backup.submitted.isCompleted, "no second store beside the first")
            if (!isKept) {
                assertTrue(runCatching { custody.forgetAccount(me) }.exceptionOrNull() is BackupUnavailable, "nobody knows what comes yet")
                assertEquals(listOf("owed-removal.${me.hex}"), phone.names().toList())
            }
            phone.backup.held!!.complete(Unit)
            // It has ended when the next question is answered.
            if (isKept) {
                assertEquals(Backup.Kept, phone.start().run { while (phone.backup.there.isEmpty()) yield(); backUp(me, key.publicKey) { key.publicKey } })
                val entry = phone.backup.there.entries.single().let { BackupEntry.read(it.key, it.value)!! }
                assertTrue(key.readSeed { it.contentEquals(entry.seed) }, "the array was not cleared under Google's hands")
            } else {
                custody.tidy()
                assertEquals(0, phone.backup.there.size)
                custody.tidy()
                assertEquals(1, phone.names().size, "it is this start's own")
                phone.start().tidy()
                assertEquals(emptySet<String>(), phone.names())
            }
        }
    }

    @Test fun aSignOutWithoutPlayServicesOwesTheCopyAndNoOtherOneGoesForIt() = test {
        val phone = handset(KeyReach.AlsoByCable)
        val (mine, others) = AccountKey() to AccountKey()
        phone.start().storeJoined(me, mine, on)
        assertEquals(Backup.Kept, phone.start().backUp(me, mine.publicKey) { mine.publicKey })
        phone.backup.isDown = true
        phone.start().signOut()
        assertTrue(runCatching { phone.start().payCopies() }.exceptionOrNull() is BackupUnavailable)
        assertTrue(runCatching { phone.start().tidy() }.exceptionOrNull() is BackupUnavailable)
        phone.start().storeJoined(other, others, on)
        assertEquals(SecretRead.Unavailable, phone.start().recover(me, mine.publicKey, on))
        phone.backup.isDown = false
        for (moment in phone.moments { assertEquals(Backup.Kept, it.backUp(other, others.publicKey) { others.publicKey }) }) {
            assertEquals(SecretRead.Absent, moment.start().recover(me, mine.publicKey, on), "the key of a scan that was signed out does not come back")
            moment.start().tidy()
            assertFalse(BackupEntry.name(me, mine.publicKey) in moment.backup.there)
            assertEquals(others.publicKey, moment.start().accountKey(other, others.publicKey, true).said())
        }
        assertEquals(setOf(BackupEntry.name(other, others.publicKey)), phone.backup.there.keys)
        // The same key by another scan: the old copy goes, and the new one stays.
        phone.start().signOut()
        phone.start().storeJoined(other, others, on)
        assertEquals(Backup.Kept, phone.start().backUp(other, others.publicKey) { others.publicKey })
        phone.start().tidy()
        assertEquals(setOf(BackupEntry.name(other, others.publicKey)), phone.backup.there.keys)
    }

    @Test fun aScannedKeyWithoutARecordOfItsCopyStaysUntilThereIsOne() = test {
        val phone = handset(KeyReach.AlsoByCable)
        val key = AccountKey()
        phone.start().storeJoined(me, key, on)
        phone.start().storeDeviceKey(DeviceKey(), on)
        // The record cannot be written: something is in its place that no file replaces.
        val place = phone.files.resolve(SecretItem.OwedJoinedRemoval(me, key.publicKey).name)
        assertTrue(place.resolve("x").mkdirs())
        assertTrue(runCatching { phone.start().signOut() }.exceptionOrNull() is SecretsUnavailable)
        assertFalse("device-key" in phone.names())
        assertTrue(phone.names().any { it.startsWith("local-account-key.") })
        assertTrue(place.deleteRecursively())
        phone.start().signOut()
        assertEquals(setOf(place.name), phone.names())
    }

    @Test fun oneRecordThatCannotBeWrittenHoldsNoOtherKeyBack() = test {
        for (stuck in listOf(me, other)) {
            val phone = handset()
            val keys = listOf(me, other).associateWith { AccountKey() }
            for ((account, key) in keys) phone.start().storeJoined(account, key, on)
            assertTrue(phone.files.resolve(SecretItem.OwedJoinedRemoval(stuck, keys.getValue(stuck).publicKey).name).resolve("x").mkdirs())
            assertTrue(runCatching { phone.start().signOut() }.exceptionOrNull() is SecretsUnavailable)
            assertEquals(listOf(stuck), keys.keys.filter { phone.start().accountKeys(it).isNotEmpty() })
        }
    }

    /** A deleted account and a replaced key: without the record on the disk nothing says that a copy must go, so the key stays until there is one. */
    @Test fun noKeyGoesBeforeItsDebtIsWritten() = test {
        for (isDeleted in listOf(true, false)) {
            val phone = handset()
            val (old, new) = AccountKey() to AccountKey()
            phone.start().storeMade(me, old)
            assertEquals(Backup.Kept, phone.start().backUp(me, old.publicKey) { old.publicKey })
            phone.start().storePending(me, new, old.publicKey)
            phone.start().promote(me, new.publicKey)
            suspend fun go() = phone.start().run { if (isDeleted) forgetAccount(me) else retireReplaced(me, new.publicKey) }
            val place = phone.files.resolve(SecretItem.OwedRemoval(me, old.publicKey.takeIf { !isDeleted }).name)
            assertTrue(place.resolve("x").mkdirs())
            assertTrue(runCatching { go() }.exceptionOrNull() is SecretsUnavailable)
            assertTrue(place.deleteRecursively())
            assertEquals(old.publicKey, phone.start().accountKey(me, old.publicKey, true).said(), "$isDeleted")
            go()
            assertEquals(SecretRead.Absent, phone.start().accountKey(me, old.publicKey, false))
            assertEquals(0, phone.backup.there.size)
        }
    }

    /** The first copy takes long, and what the second one was told meanwhile is not true any more when its turn comes. */
    @Test fun whatTheServerSaidBeforeTheTurnDoesNotCount() = test {
        for (isIncoming in listOf(true, false)) {
            val phone = handset()
            val accounts = List(6) { ID16(9u, it.toULong()) }
            val keys = accounts.associateWith { AccountKey() }
            for (account in accounts) phone.start().storeMade(account, keys.getValue(account))
            val heads: MutableMap<ID16, Bytes32?> = accounts.associateWithTo(ConcurrentHashMap()) { keys.getValue(it).publicKey }
            val custody = phone.start()
            suspend fun backUp(at: Int) = custody.backUp(accounts[at], keys.getValue(accounts[at]).publicKey) { heads[it] }
            for (at in 0..2) assertEquals(Backup.Kept, backUp(at))
            if (!isIncoming) heads[accounts[1]] = AccountKey().publicKey
            phone.backup.held = CompletableDeferred()
            phone.backup.submitted = CompletableDeferred()
            runBlocking {
                val first = async(Dispatchers.Default) { backUp(3) }
                phone.backup.submitted.await()
                val second = async(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { backUp(if (isIncoming) 0 else 4) }
                heads[if (isIncoming) accounts[0] else accounts[1]] = if (isIncoming) AccountKey().publicKey else keys.getValue(accounts[1]).publicKey
                phone.backup.held!!.complete(Unit)
                assertEquals(Backup.Kept, first.await())
                assertEquals(if (isIncoming) Backup.StaysHere else Backup.NoRoom, second.await())
            }
            assertEquals((0..3).map { BackupEntry.name(accounts[it], keys.getValue(accounts[it]).publicKey) }.toSet(), phone.backup.there.keys)
        }
    }

    /** The answers change while one is looked for that can go. */
    @Test fun whatMakesRoomIsLookedAtRightBeforeItGoes() = test {
        val phone = handset()
        val accounts = List(5) { ID16(9u, it.toULong()) }
        val keys = accounts.associateWith { AccountKey().also { key -> phone.start().storeMade(it, key) } }
        val heads: MutableMap<ID16, Bytes32?> = accounts.associateWithTo(HashMap()) { keys.getValue(it).publicKey }
        suspend fun backUp(at: Int, asked: (ID16) -> Unit = {}) = phone.start().backUp(accounts[at], keys.getValue(accounts[at]).publicKey) { asked(it); heads[it] }
        for (at in 0..3) assertEquals(Backup.Kept, backUp(at))
        val there = phone.backup.there.keys.toSet()
        heads[accounts[1]] = AccountKey().publicKey
        assertEquals(Backup.NoRoom, backUp(4) { if (it == accounts[4]) heads[accounts[1]] = keys.getValue(accounts[1]).publicKey })
        assertEquals(there, phone.backup.there.keys)
        // The account of the key that comes has another list when one was found.
        heads[accounts[1]] = AccountKey().publicKey
        assertEquals(Backup.StaysHere, backUp(4) { if (it == accounts[1]) heads[accounts[4]] = AccountKey().publicKey })
        heads[accounts[4]] = keys.getValue(accounts[4]).publicKey
        var asked = 0
        assertEquals(Backup.Waits, backUp(4) { if (it == accounts[4] && ++asked == 2) heads[accounts[1]] = keys.getValue(accounts[1]).publicKey })
        assertEquals(there, phone.backup.there.keys)
    }

    @Test fun whatIsOnItsWayThereNeedsRoomToo() = test {
        val phone = handset()
        val accounts = List(5) { ID16(9u, it.toULong()) }
        val keys = accounts.map { AccountKey().also { key -> phone.start().storeMade(it, key) } }
        val custody = phone.start(50.milliseconds)
        suspend fun backUp(at: Int) = custody.backUp(accounts[at], keys[at].publicKey) { keys[accounts.indexOf(it)].publicKey }
        for (at in 0..2) assertEquals(Backup.Kept, backUp(at))
        val held = CompletableDeferred<Unit>().also { phone.backup.held = it }
        assertEquals(Backup.Waits, backUp(3))
        phone.backup.held = null
        assertEquals(Backup.NoRoom, backUp(4))
        held.complete(Unit)
    }

    @Test fun aDebtThatCannotBePaidHoldsOnlyItsOwnBack() = test {
        for (isSlow in listOf(true, false)) {
            val phone = handset()
            val (mine, others, next) = Triple(AccountKey(), AccountKey(), AccountKey())
            phone.start().storeMade(me, mine)
            assertEquals(Backup.Kept, phone.start().backUp(me, mine.publicKey) { mine.publicKey })
            phone.start().storeMade(other, others)
            assertEquals(Backup.Kept, phone.start().backUp(other, others.publicKey) { others.publicKey })
            val held = CompletableDeferred<Unit>()
            if (isSlow) phone.backup.held = held else phone.backup.stuck += BackupEntry.name(me, mine.publicKey)
            val custody = phone.start(200.milliseconds)
            assertTrue(runCatching { custody.forgetAccount(me) }.exceptionOrNull() is BackupUnavailable)
            phone.backup.held = null
            // The other one is gone from the phone, not from Block Store.
            assertTrue(phone.files.resolve(SecretItem.Account(Origin.Made, other, others.publicKey).name).delete())
            assertEquals(others.publicKey, custody.recover(other, others.publicKey, on).said())
            assertEquals(Backup.Kept, custody.backUp(other, others.publicKey) { others.publicKey })
            assertEquals(if (isSlow) SecretRead.Unavailable else SecretRead.Absent, custody.recover(me, mine.publicKey, on))
            custody.storeMade(me, next)
            assertEquals(Backup.Waits, custody.backUp(me, next.publicKey) { next.publicKey }, "nobody knows yet what the debt will take")
            held.complete(Unit)
        }
    }

    @Test fun aCopyOnItsWayIsWaitedForByWhoeverAsksForIt() = test {
        val phone = handset()
        val key = AccountKey()
        phone.start().storeMade(me, key)
        val custody = phone.start()
        phone.backup.held = CompletableDeferred()
        runBlocking {
            val copy = async(Dispatchers.Default) { custody.backUp(me, key.publicKey) { key.publicKey } }
            phone.backup.submitted.await()
            copy.cancelAndJoin()
            assertTrue(phone.files.resolve(SecretItem.Account(Origin.Made, me, key.publicKey).name).delete())
            val back = async(Dispatchers.Unconfined) { custody.recover(me, key.publicKey, on).said() }
            assertFalse(back.isCompleted)
            phone.backup.held!!.complete(Unit)
            assertEquals(key.publicKey, back.await())
        }
    }

    /** The debt is there when the entries are read, and is paid and struck off right after. */
    @Test fun aCopyThatWasOwedWhenItWasReadDoesNotComeBack() = test {
        val phone = handset()
        val key = AccountKey()
        phone.start().storeJoined(me, key, on)
        assertEquals(Backup.Kept, phone.start().backUp(me, key.publicKey) { key.publicKey })
        phone.start().signOut()
        phone.backup.answered = { assertTrue(phone.files.resolve(phone.names().single()).delete()) }
        assertEquals(SecretRead.Absent, phone.start().recover(me, key.publicKey, on))
        assertEquals(emptySet<String>(), phone.names())
    }

    @Test fun aKeyDoesNotComeBackForAnAccountThatWasDeletedMeanwhile() = test {
        val phone = handset()
        val key = AccountKey()
        phone.start().storeMade(me, key)
        assertEquals(Backup.Kept, phone.start().backUp(me, key.publicKey) { key.publicKey })
        val custody = phone.start()
        phone.backup.answered = {
            phone.backup.answered = {}
            custody.forgetAccount(me)
        }
        assertEquals(SecretRead.Absent, custody.recover(me, key.publicKey, on))
        assertEquals(setOf("owed-removal.${me.hex}"), phone.names())
    }

    // Who asked has gone

    @Test fun whatWasReadThereForNobodyIsCleared() = test {
        val phone = handset()
        val key = AccountKey()
        phone.start().storeMade(me, key)
        assertEquals(Backup.Kept, phone.start().backUp(me, key.publicKey) { key.publicKey })
        val custody = phone.start()
        for (isGone in listOf(true, false)) {
            var read = emptyMap<String, ByteArray>()
            runBlocking {
                val call = async(Dispatchers.Default, CoroutineStart.LAZY) { custody.recover(me, key.publicKey, on) }
                phone.backup.answered = { answer -> read = answer; if (isGone) call.cancel() }
                call.join()
                assertEquals(isGone, call.isCancelled)
            }
            assertEquals(1, read.size)
            assertTrue(read.values.single().all { it == 0.toByte() }, "$isGone")
        }
    }

    /** Whoever asked goes while Block Store or the server is asked: entries, encryption, the account's list. */
    @Test fun aCopyThatNobodyWaitsForLeavesNoKeyOpen() = test {
        for (point in 1..3) {
            val phone = handset()
            val key = AccountKey()
            phone.start().storeMade(me, key)
            phone.keys.opened.clear()
            val isThere = CompletableDeferred<Unit>()
            var points = 0
            suspend fun stop() { if (++points == point) { isThere.complete(Unit); awaitCancellation() } }
            phone.backup.before = { stop() }
            runBlocking {
                val copy = async(Dispatchers.Default) { phone.start().backUp(me, key.publicKey) { stop(); key.publicKey } }
                isThere.await()
                assertTrue(phone.keys.opened.any { opened -> opened.any { it != 0.toByte() } }, "the key is open at $point")
                copy.cancelAndJoin()
            }
            assertTrue(phone.keys.opened.all { opened -> opened.all { it == 0.toByte() } }, "cleared after $point")
        }
    }

    /**
     * The keys that a call under way holds, which nobody outside is given: they are in the fields of its continuations. A change of the compiler that moves them makes the test fail, and never
     * pass.
     */
    private fun keysHeldBy(call: Job): Set<AccountKey> {
        val waiting = ArrayDeque<Any>(listOf(generateSequence(call) { it.children.firstOrNull() }.last()))
        val seen = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
        val keys = Collections.newSetFromMap(IdentityHashMap<AccountKey, Boolean>())
        while (waiting.isNotEmpty()) {
            val one = waiting.removeFirst()
            if (!seen.add(one)) continue
            val fields = generateSequence<Class<*>>(one.javaClass) { it.superclass }.takeWhile { !it.name.startsWith("java.") }.flatMap { it.declaredFields.asSequence() }
            for (field in fields.filter { !Modifier.isStatic(it.modifiers) && !it.type.isPrimitive }) {
                field.isAccessible = true
                when (val value = field.get(one)) {
                    is AccountKey -> keys += value
                    is Continuation<*> -> waiting += value
                }
            }
        }
        return keys
    }

    /** Whoever asked goes while the key that came back is written, or when it is written and on its way to them. */
    @Test fun aKeyThatCameBackForNobodyIsClosed() = test {
        for (isWritten in listOf(false, true)) {
            val phone = handset()
            val key = AccountKey()
            phone.start().storeMade(me, key)
            assertEquals(Backup.Kept, phone.start().backUp(me, key.publicKey) { key.publicKey })
            val head = key.publicKey
            assertTrue(phone.files.deleteRecursively())
            val custody = phone.start()
            var held = emptySet<AccountKey>()
            runBlocking {
                val call = async(Dispatchers.Default, CoroutineStart.LAZY) { custody.recover(me, head, on) }
                phone.keys.before = {
                    if (held.isEmpty()) held = keysHeldBy(call)
                    if (!isWritten) call.cancel()
                }
                phone.backup.clearing = { if (isWritten && held.isNotEmpty()) call.cancel() }
                call.join()
                assertTrue(call.isCancelled)
            }
            assertEquals(listOf(head), held.map { it.publicKey }, "the key that came back")
            assertTrue(runCatching { held.single().readSeed { } }.exceptionOrNull() is IllegalStateException, "closed, written: $isWritten")
        }
    }

    // Going

    private suspend fun Handset.filled(key: AccountKey, joined: AccountKey, pending: AccountKey) = start().run {
        storeMade(me, key)
        storeJoined(other, joined, on)
        storePending(me, pending, key.publicKey)
        storeDeviceKey(DeviceKey(), on)
        storePrekey(PrekeyPrivate(), on)
        for (item in listOf(SecretItem.Session, SecretItem.PushSecret, SecretItem.CountdownTagKey)) write(item, Secret.random(), on)
        for (item in listOf(SecretItem.EndedSession, SecretItem.SignOutToken(me), SecretItem.ResetProof(true, me, 1u, me), SecretItem.ResetProof(false, other, 1u, me))) writeOwed(item, Secret.random())
        assertEquals(Backup.Kept, backUp(me, key.publicKey) { key.publicKey })
    }

    /**
     * The order of 2.24: session file and store first, keys last. So a death in between leaves keys that nobody expects, and none of them is ever called lost. The other way round
     * the session would still say "enrolled" beside no key, and two starts later the phone would enroll a device for somebody who has signed out.
     */
    @Test fun signOutLeavesWhatIsMadeHereAndWhatIsOwedAndADeathAtAnyStepIsMadeGood() = test {
        val phone = handset()
        val (key, joined, pending) = Triple(AccountKey(), AccountKey(), AccountKey())
        phone.filled(key, joined, pending)
        val calls = phone.backup.calls
        val moments = phone.moments { it.signOut() }
        assertTrue(moments.size > 12)
        assertTrue(moments.map { it.names().size }.toSet().size >= 7, "each file goes by itself")
        for (moment in moments) {
            // The next start, nobody signed in.
            val said = moment.start().deviceKey(isExpected = false)
            assertTrue(said is SecretRead.Present || said == SecretRead.Absent)
            if (moment.start().accountKey(other, joined.publicKey, false) is SecretRead.Present) assertEquals(5, moment.names().count { it in DEVICE || it.startsWith("prekey.") }, "the key of a scan goes first")
            moment.start().signOut()
            assertEquals(
                setOf("ended-session", "sign-out-token", "reset-proof", "reset-ask", "account-key", "pending-account-key", "owed-joined-removal"), moment.names().map { it.substringBefore('.') }.toSet(),
            )
            assertEquals(1, moment.backup.there.size)
            assertEquals(calls, moment.backup.calls + calls, "it asks Block Store nothing")
            assertEquals("", moment.folder.resolve("key-loss").takeIf { it.exists() }?.readText().orEmpty())
            // Another account signs in at once.
            assertEquals(SecretRead.Absent, moment.start().deviceKey(isExpected = false))
            moment.start().storeDeviceKey(DeviceKey(), on)
        }
    }

    /** A write that died before its last step, of whatever secret, and Sign Out comes before any [KeyCustody.tidy]. */
    @Test fun noUnfinishedSecretOutlivesSignOutOrTheAccount() = test {
        val phone = handset()
        phone.filled(AccountKey(), AccountKey(), AccountKey())
        assertEquals(12, phone.names().size)
        for (name in phone.names()) for (isSignOut in listOf(true, false)) {
            val moment = phone.copy()
            assertTrue(moment.files.resolve(name).renameTo(moment.files.resolve("$name.new")))
            if (isSignOut) moment.start().signOut() else moment.start().forgetAccount(me)
            assertEquals(emptyList<String>(), moment.names().filter { it.endsWith(".new") })
        }
    }

    @Test fun whatWaitedWhileThePersonSignedOutWritesNothing() = test {
        val writes: List<suspend KeyCustody.(SessionLease) -> Unit> = listOf(
            { storeDeviceKey(DeviceKey(), it) }, { storePrekey(PrekeyPrivate(), it) }, { storeJoined(me, AccountKey(), it) }, { write(SecretItem.PushSecret, Secret.random(), it) },
            { val _ = recover(other, scanned.publicKey, it) },
        )
        for ((at, write) in writes.withIndex()) {
            val phone = handset(KeyReach.AlsoByCable)
            phone.start().storeJoined(other, scanned, on)
            assertEquals(Backup.Kept, phone.start().backUp(other, scanned.publicKey) { scanned.publicKey })
            phone.start().signOut()
            phone.names().forEach { assertTrue(phone.files.resolve(it).delete()) }
            phone.start().storePrekey(PrekeyPrivate(), on)
            val (custody, lease) = phone.start() to Lease()
            runBlocking {
                var late: Deferred<Result<Unit>>? = null
                // In the middle of Sign Out: it asks for its turn while the session was on a moment ago, and gets it when it is over.
                phone.look = {
                    phone.look = {}
                    late = async(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { runCatching { custody.write(lease) } }
                    lease.isOver = true
                }
                custody.signOut()
                assertTrue(late!!.await().exceptionOrNull() is StoreRetired, "$at")
            }
            assertEquals(emptySet<String>(), phone.names(), "$at")
        }
    }

    @Test fun aDeletedAccountIsGoneEverywhereAndNoOtherOneIs() = test {
        val phone = handset(KeyReach.AlsoByCable)
        val (key, joined, pending) = Triple(AccountKey(), AccountKey(), AccountKey())
        phone.filled(key, joined, pending)
        assertEquals(Backup.Kept, phone.start().backUp(other, joined.publicKey) { joined.publicKey })
        phone.keys.refusals["plain.messages.account.1"] = Reason.Broken
        repeat(2) { val _ = phone.start().accountKey(me, key.publicKey, true) }
        phone.keys.refusals.clear()
        for (moment in phone.moments { it.forgetAccount(me) }) {
            moment.start().forgetAccount(me)
            moment.start().tidy()
            assertEquals(emptyList<String>(), moment.names().filter { it.substringAfter('.').startsWith(me.hex) && !it.startsWith("sign-out-token.") })
            assertEquals(joined.publicKey, moment.start().accountKey(other, joined.publicKey, true).said())
            assertEquals(setOf(BackupEntry.name(other, joined.publicKey)), moment.backup.there.keys)
        }
        // Block Store does not answer: what is here goes all the same, and it is said that something is left.
        phone.backup.isDown = true
        assertTrue(runCatching { phone.start().forgetAccount(other) }.exceptionOrNull() is IOException)
        assertTrue("owed-removal.${other.hex}" in phone.names())
        assertEquals(emptyList<String>(), phone.names().filter { it.startsWith("local-account-key.") })
    }

    @Test fun aSignOutOnALockedPhoneIsFinished() = test {
        val phone = handset()
        phone.start().storeJoined(me, AccountKey(), on)
        phone.start().storeDeviceKey(DeviceKey(), on)
        phone.keys.isPhoneUnlocked = false
        phone.start().signOut()
        phone.start().payCopies()
        assertEquals(emptySet<String>(), phone.names())
        assertEquals(emptySet<String>(), phone.keys.there.keys)
    }

    private val scanned = AccountKey()

    private companion object {
        val DEVICE = setOf("device-key", "session", "push-secret", "countdown-tag-key")
    }
}
