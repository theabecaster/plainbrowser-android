package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** What an account keeps of itself on the server (protocol 9A): `profile-seal.json`, and the cases of `ProfileSealTests.swift`. */
class ProfileSealTests {
    private val key = AccountKey()
    private val account = ID16.random()

    private fun profile(name: String, photo: ByteArray? = null, at: ULong = 1u) = AccountProfile(name, photo?.let(::Blob), at)
    private fun seal(profile: AccountProfile) = ProfileSeal.seal(profile, key, account)
    private fun open(blob: ByteArray, with: AccountKey = key, of: ID16 = account) = ProfileSeal.open(blob, with, of)

    private fun profileIn(row: Row) =
        AccountProfile(points(row.text("name")), row.textOrNull("photo")?.let { Blob(unhex(it)) }, row.text("updated_at").toULong()).also { row.done() }

    /** What the file says of a blob, beside what came of it here. */
    private fun assertOpens(row: Row, opened: AccountOpened<AccountProfile>) {
        val name = row.text("name")
        assertEquals(row.text("opens"), wordOf(opened, "profile"), name)
        if (opened is AccountOpened.Read) assertEquals(profileIn(row.row("profile")), opened.value, name)
    }

    @Test fun `each recorded profile, blob and size`() = vectors("profile-seal.json") { file ->
        val account = need(ID16.of(file.hex("account")))
        val key = AccountKey(Secret.owning(file.hex("account_seed")))
        val another = AccountKey(Secret.owning(file.hex("another_seed")))
        val anotherAccount = need(ID16.of(file.hex("another_account")))
        val keyID = ProfileSeal.keyID(key.publicKey)
        assertEquals(file.text("key_id"), keyID.hex)
        val secret = ProfileSeal.key(key, account)
        assertEquals(file.text("key"), secret.read(::hexOf))
        assertEquals(file.text("aad"), hexOf(ProfileSeal.aad(account, keyID)))
        assertEquals(file.int("max_photo_bytes"), ProfileSeal.MAX_PHOTO_BYTES)
        val nonce = file.hex("nonce")
        file.each("sealed") {
            val plain = ProfileSeal.plaintext(profileIn(it.row("given")))
            assertEquals(it.text("plaintext"), hexOf(plain), it.text("name"))
            assertEquals(it.text("blob"), hexOf(sealedByHand(plain, secret, keyID, ProfileSeal.aad(account, keyID), nonce)), it.text("name"))
            assertOpens(it, ProfileSeal.open(it.hex("blob"), key, account))
        }
        file.each("opens") {
            assertOpens(it, when (val who = it.text("opened_by")) {
                "the account" -> ProfileSeal.open(it.hex("blob"), key, account)
                "another account key" -> ProfileSeal.open(it.hex("blob"), another, account)
                "another account" -> ProfileSeal.open(it.hex("blob"), key, anotherAccount)
                else -> error("nobody is $who")
            })
        }
        file.each("sizes") {
            val big = profile(points(it.text("name")), ByteArray(it.int("photo_bytes")), 7u)
            if (it.isNull("blob_bytes")) refuses(CanonicalError.BadLength, "$it") { ProfileSeal.seal(big, key, account) }
            else assertEquals(it.int("blob_bytes"), ProfileSeal.seal(big, key, account).size, "$it")
        }
    }

    @Test fun roundTripsTheNameAndPhoto() {
        val profile = profile("Beatriz González", ByteArray(5000) { (it % 251).toByte() }, 1_796_378_400_000u)
        val blob = seal(profile)
        assertEquals(profile, read(open(blob)))
        assertEquals(1, blob[0].toInt())
        assertArrayEquals(ProfileSeal.keyID(key.publicKey).bytes, blob.copyOfRange(1, 17))
        assertEquals(0, (blob.size - AccountSeal.MIN_BYTES) % 1024)
        expect("Beatriz" !in String(blob, Charsets.ISO_8859_1))
        assertEquals(listOf("AccountProfile", "Read"), listOf(profile, open(blob)).map { it.toString() })
    }

    @Test fun theNamesLengthIsHidden() {
        val short = seal(profile("Al"))
        assertEquals(short.size, seal(profile("é".repeat(64))).size)
        // Two seals of one profile differ: each has a nonce of its own.
        expect(!seal(profile("Al")).contentEquals(short))
    }

    @Test fun anotherKeyOrAccountCannotOpenIt() {
        val blob = seal(profile("Ana"))
        assertEquals(AccountOpened.OtherKey, open(blob, with = AccountKey()))
        assertEquals(AccountOpened.Unreadable, open(blob, of = ID16.random()))
    }

    @Test fun tamperingAndNewerVersions() {
        val blob = seal(profile("Ana"))
        for (at in blob.indices.filter { it < 60 || it > blob.size - 20 }) {
            val said = when (at) { 0 -> continue; in 1..16 -> AccountOpened.OtherKey; else -> AccountOpened.Unreadable }
            assertEquals(said, open(flipped(blob, at)), "$at")
        }
        for (size in listOf(0, 1, 44, 45, blob.size - 1)) assertEquals(AccountOpened.Unreadable, open(blob.copyOf(size)), "$size")
        fun version(n: Int) = blob.clone().also { it[0] = n.toByte() }
        for (newer in listOf(2, 127, 128, 255)) assertEquals(AccountOpened.NewerVersion, open(version(newer)), "$newer")
        assertEquals(AccountOpened.Unreadable, open(version(0)))
    }

    @Test fun aPhotoTooLargeIsRefused() {
        refuses(CanonicalError.BadLength) { seal(profile("Ana", ByteArray(MessagesRules.profileBlobMaxBytes))) }
        // The largest photo that the app allows fits beside the longest name.
        expect(seal(profile("é".repeat(64), ByteArray(ProfileSeal.MAX_PHOTO_BYTES))).size <= MessagesRules.profileBlobMaxBytes)
    }

    /** Neither the plaintext that is sealed nor the one that was opened stays, however the reading ends. */
    @Test fun `the plaintext is cleared on every way out`() {
        class Stop : RuntimeException()
        val (secret, aad) = Secret.random() to ByteArray(3)
        val plain = ByteArray(1024) { 1 }
        val blob = AccountSeal.seal(plain, secret, id(1), aad)
        val kept = arrayListOf(plain)
        fun <T : Any> open(read: () -> T?) = AccountSeal.open(blob, secret, id(1), aad, blob.size) { expect(it.all { b -> b == 1.toByte() }); kept += it; read() }
        assertEquals(7, read(open { 7 }))
        assertEquals(AccountOpened.Unreadable, open<Int> { null })
        assertEquals(AccountOpened.Unreadable, open<Int> { throw CanonicalException(CanonicalError.BadValue) })
        assertThrows<Stop> { open<Int> { throw Stop() } }
        assertEquals(5, kept.size)
        for (p in kept) expect(p.all { it == 0.toByte() })
        secret.close()
        val another = ByteArray(8) { 1 }
        assertThrows<IllegalStateException> { AccountSeal.seal(another, secret, id(1), aad) }
        expect(another.all { it == 0.toByte() })
    }

    /** Also for what would be refused anyway, so that nothing is written down before the key is there. */
    @Test fun `a closed account key is a mistake, whatever the profile or the blob`() {
        val closed = AccountKey()
        val blob = ProfileSeal.seal(profile("Ana"), closed, account)
        closed.close()
        for (photo in listOf(null, ByteArray(MessagesRules.profileBlobMaxBytes))) assertThrows<IllegalStateException> { ProfileSeal.seal(profile("Ana", photo), closed, account) }
        for (given in listOf(blob, flipped(blob, 1), byteArrayOf(2), ByteArray(0))) assertThrows<IllegalStateException> { ProfileSeal.open(given, closed, account) }
    }

    /** One byte more than the server keeps is not opened, so nobody makes the phone work on it. */
    @Test fun `a blob over the limit is not opened`() {
        val keyID = ProfileSeal.keyID(key.publicKey)
        val plain = ProfileSeal.plaintext(profile("Ana"))
        val large = plain + ByteArray(1024 * 160)
        val blob = ProfileSeal.key(key, account).use { AccountSeal.seal(large, it, keyID, ProfileSeal.aad(account, keyID)) }
        assertEquals(AccountOpened.Unreadable, open(blob))
    }
}

/** As [AccountSeal.seal], with the nonce of a recorded file. */
fun sealedByHand(plain: ByteArray, key: Secret, keyID: ID16, aad: ByteArray, nonce: ByteArray): ByteArray =
    byteArrayOf(1) + keyID.bytes + nonce + Crypto.sealBox(key, nonce, aad, plain)

/** The word that the recorded files have for what came of opening. */
fun wordOf(opened: AccountOpened<*>, read: String): String = when (opened) {
    is AccountOpened.Read -> read
    AccountOpened.OtherKey -> "other_key"
    AccountOpened.NewerVersion -> "newer_version"
    AccountOpened.Unreadable -> "unreadable"
}

fun <T : Any> read(opened: AccountOpened<T>): T {
    expect(opened is AccountOpened.Read, "$opened")
    return (opened as AccountOpened.Read).value
}
