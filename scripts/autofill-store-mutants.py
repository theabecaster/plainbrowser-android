#!/usr/bin/env python3
"""Breaks the rules of AutoFill's store one by one, in a copy, and checks that the tests of :core:storage notice each.

scripts/autofill-store-mutants.py [part of a name ...]

Runs in the job queue. It takes about half a minute for each rule. Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

ADDRESSES, CARDS = "AutoFillAddresses.kt", "CardStore.kt"

# Name, file, the line as it is, the line broken.
BREAKS = [
    # The addresses
    ("addresses: the last saved comes first", ADDRESSES, "ORDER BY rowid", "ORDER BY rowid DESC"),
    ("addresses: a change moves it to the end", ADDRESSES, "INSERT INTO androidAddress (id, fields, changedAt) VALUES (?, ?, ?) ON CONFLICT (id) DO UPDATE SET fields = excluded.fields, changedAt = excluded.changedAt",
     "INSERT OR REPLACE INTO androidAddress (id, fields, changedAt) VALUES (?, ?, ?)"),
    ("addresses: one more than the limit", ADDRESSES, "count >= FixedChoices", "count > FixedChoices"),
    ("addresses: a full list takes no change", ADDRESSES, "if (isNew && count", "if (count"),
    ("addresses: unreadable is empty", ADDRESSES, "if (it.isEmpty() && rows.isNotEmpty()) throw", "if (false) throw"),
    ("addresses: one damaged hides all", ADDRESSES, "if (it.isEmpty() && rows.isNotEmpty())", "if (it.size < rows.size)"),
    ("addresses: a missing field is empty", ADDRESSES, 'text("line1") ?: return null', 'text("line1").orEmpty()'),
    ("addresses: two fields change places", ADDRESSES, '"line1" to line1, "line2" to line2', '"line1" to line2, "line2" to line1'),
    ("addresses: a delete does nothing", ADDRESSES, "DELETE FROM androidAddress WHERE id = ?", "DELETE FROM androidAddress WHERE id = ? AND 0"),
    ("addresses: a closed screen cuts a save short", ADDRESSES, "withContext(NonCancellable)", "withContext(kotlin.coroutines.EmptyCoroutineContext)"),
    ("addresses: a read that was given up is a failure", ADDRESSES, "            throw cancelled\n", "            throw AutoFillFailure(AutoFillFailure.Reason.Store)\n"),
    ("addresses: an error tells its text", ADDRESSES, "catch (_: Exception) {\n            throw AutoFillFailure(AutoFillFailure.Reason.Store)", "catch (error: Exception) {\n            throw error"),
    ("a failure has a text", ADDRESSES, "Exception(null, null)", "Exception(reason.name, null)"),
    # The cards' list
    ("cards: a list that cannot be read is empty", CARDS, "SealedFiles.Answer.NotNow, SealedFiles.Answer.Refused, SealedFiles.Answer.Shut -> throw AutoFillFailure(Reason.Store)", "SealedFiles.Answer.NotNow, SealedFiles.Answer.Refused, SealedFiles.Answer.Shut -> emptyList()"),
    ("cards: a lost list is empty", CARDS, "emptyList<SavedCard>().also { isLossUntold = true }", "emptyList()"),
    ("cards: a list that cannot be read is gone", CARDS, "        SavedCards.Unreadable\n    }", "        SavedCards.Gone\n    }"),
    ("cards: a list with none is some", CARDS, "if (cards.isEmpty()) noCards() else", "if (false) noCards() else"),
    ("cards: the Keystore is asked where no card ever was", CARDS, "            if (folder().names().isEmpty()) return@inTurn noCards()\n", "            vault.publicKey()\n"),
    ("cards: without a lock there were always some", CARDS, "                if (list.names().isEmpty()) {", "                if (false) {"),
    ("cards: without a lock they are only hidden", CARDS, "                deleteAll()\n                isLossUntold = true\n                return", "                isLossUntold = true\n                return"),
    ("cards: a list that cannot be deleted is gone", CARDS, "                deleteAll()\n                isLossUntold = true\n", "                val _ = runCatching { deleteAll() }\n                isLossUntold = true\n"),
    ("cards: a wrong no deletes the cards", CARDS, "                if (!isPairGone()) throw AutoFillFailure(Reason.Store)\n", ""),
    ("cards: a pair that fails for now is gone", CARDS, "        refusal.isForGood\n    }", "        true\n    }"),
    ("cards: a file that nobody needs stays", CARDS, "            tidy(cards)\n            if", "            if"),
    ("cards: a list without cards stays", CARDS, "        if (cards.isEmpty()) return list.delete(LIST)\n", ""),
    # Saving
    ("cards: saved without a lock", CARDS, "            if (!vault.isDeviceSecure) throw AutoFillFailure(Reason.NoLock)\n            val key", "            val key"),
    ("cards: a key that fails for now is dead", CARDS, "                if (!refusal.isForGood) throw refusal\n                deleteAll()\n                vault.make()", "                deleteAll()\n                vault.make()"),
    ("cards: a new pair leaves the old cards", CARDS, "                deleteAll()\n                vault.make()", "                vault.make()"),
    ("cards: one more than the limit", CARDS, "cards.size >= FixedChoices", "cards.size > FixedChoices"),
    ("cards: a full list takes no change", CARDS, "if (place < 0 && cards.size", "if (cards.size"),
    ("cards: a changed card moves to the end", CARDS, "cards.toMutableList().also { it[place] = saved }", "cards.filter { it.summary.id != card.id } + saved"),
    ("cards: a change writes over the old file", CARDS, "SavedCard(card.summary, UUID.randomUUID())", "SavedCard(card.summary, cards.getOrNull(place)?.version ?: UUID.randomUUID())"),
    ("cards: the list is written before the card", CARDS, "                file(saved).replaceBytes(sealed(card, saved, key))\n                // From here on the save counts.\n                write(next)\n", "                write(next)\n                file(saved).replaceBytes(sealed(card, saved, key))\n"),
    ("cards: a refused save leaves its file", CARDS, "                tidy(read())\n                throw error", "                throw error"),
    ("cards: the old file stays after a save", CARDS, "            tidy(next)\n", ""),
    ("cards: a closed screen cuts a save short", CARDS, "suspend fun save(card: PaymentCard) = withContext(NonCancellable)", "suspend fun save(card: PaymentCard) = withContext(kotlin.coroutines.EmptyCoroutineContext)"),
    # Filling
    ("cards: a fill without a lock", CARDS, "        if (!vault.isDeviceSecure) throw AutoFillFailure(Reason.NoLock)\n        val cards", "        val cards"),
    ("cards: another writing than the one seen", CARDS, "if (seen !in cards)", "if (cards.none { it.summary == seen.summary })"),
    ("cards: another summary than the one seen", CARDS, "if (seen !in cards)", "if (cards.none { it.version == seen.version && it.summary.id == seen.summary.id })"),
    ("cards: another card than its summary", CARDS, "            if (card.summary.copy(brand = saved.summary.brand) != saved.summary) throw AutoFillFailure(Reason.Store)\n", ""),
    ("cards: another brand stops a fill", CARDS, "card.summary.copy(brand = saved.summary.brand) != saved.summary", "card.summary != saved.summary"),
    ("cards: a lost list leaves its files at a tap", CARDS, "        if (cards.isEmpty()) tidy(cards)\n", ""),
    ("cards: a loss is said again and again", CARDS, ".also { if (it is SavedCards.Gone) isLossUntold = false }", ""),
    ("cards: a loss hides a new card later", CARDS, "            isLossUntold = false\n            tidy(next)", "            tidy(next)"),
    ("cards: a lost caller takes the news along", CARDS, "                isLossUntold = true\n                return@inTurn noCards()", "                return@inTurn SavedCards.Gone"),
    ("cards: a lost caller stops the end of all cards", CARDS, "private suspend fun deleteAll() = withContext(NonCancellable)", "private suspend fun deleteAll() = withContext(kotlin.coroutines.EmptyCoroutineContext)"),
    ("cards: a system that fails is an error of Plain", CARDS, "catch (_: Exception) { false }", "catch (_: KeyRefusal) { false }"),
    ("cards: a cancel is a no", CARDS, "catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { false }", "catch (_: Exception) { false }"),
    ("cards: an unfinished list waits for the next read", CARDS, "            try { list.removeUnfinished() } catch (_: IOException) {}\n", ""),
    ("cards: a card without a file stays in the list", CARDS, "            write(cards.filter { it.summary.id != seen.summary.id })\n", ""),
    ("cards: a dead key leaves the cards", CARDS, "            deleteAll()\n            throw AutoFillFailure(Reason.NotFound)", "            throw AutoFillFailure(Reason.NotFound)"),
    ("cards: a fill's key that fails for now is dead", CARDS, "            if (!refusal.isForGood) throw refusal\n            deleteAll()\n            throw", "            deleteAll()\n            throw"),
    ("cards: a no fills", CARDS, "CardPrompt.Answer.Cancelled -> throw AutoFillFailure(Reason.Cancelled)", "CardPrompt.Answer.Cancelled -> opened(bytes, seen, cipher)"),
    ("cards: too many tries fill", CARDS, "CardPrompt.Answer.NotConfirmed -> throw AutoFillFailure(Reason.NotConfirmed)", "CardPrompt.Answer.NotConfirmed -> opened(bytes, seen, cipher)"),
    ("cards: a lock that went is a failure", CARDS, "CardPrompt.Answer.NoLock -> throw AutoFillFailure(Reason.NoLock)", "CardPrompt.Answer.NoLock -> throw AutoFillFailure(Reason.Store)"),
    ("cards: a sensor that fails fills", CARDS, "CardPrompt.Answer.Failed -> throw AutoFillFailure(Reason.Store)", "CardPrompt.Answer.Failed -> opened(bytes, seen, cipher)"),
    ("cards: nobody is asked", CARDS, "when (prompt.ask(cipher))", "when (CardPrompt.Answer.Confirmed)"),
    # Deleting
    ("cards: a deleted card's file stays", CARDS, "write(left)\n            tidy(left)", "write(left)"),
    ("cards: a deleted card's file goes before the list", CARDS, "            if (left.size < cards.size) write(left)\n            tidy(left)", "            tidy(left)\n            if (left.size < cards.size) write(left)"),
    ("cards: the pair goes before the list", CARDS, "        list.delete(LIST)\n        tidy(emptyList())", "        vault.delete()\n        list.delete(LIST)\n        tidy(emptyList())"),
    ("cards: the pair stays", CARDS, "            vault.delete()\n            folder()", "            folder()"),
    ("cards: an end that was cut short is forgotten", CARDS, "            vault.delete()\n            folder().resolve(LIST).deleteForGood()", "            folder().resolve(LIST).deleteForGood()\n            vault.delete()"),
    ("cards: the pair goes while there are cards", CARDS, "if (cards.isNotEmpty() || LIST !in names) return", "if (LIST !in names) return"),
    ("cards: one stuck file holds up the others", CARDS, "try { folder().resolve(name).deleteForGood() } catch (_: IOException) {}", "try { folder().resolve(name).deleteForGood() } catch (_: IOException) { return }"),
    ("cards: a list that is not whole stays", CARDS, "            list.removeUnfinished()\n", ""),
    # The seal
    ("cards: a saved card stays in memory", CARDS, "            return byteArrayOf(FORM) + wrapped + nonce + content(Cipher.ENCRYPT_MODE, secret, nonce, saved).doFinal(plain)\n        } finally {\n            secret.fill(0)\n            plain.fill(0)", "            return byteArrayOf(FORM) + wrapped + nonce + content(Cipher.ENCRYPT_MODE, secret, nonce, saved).doFinal(plain)\n        } finally {\n            secret.fill(0)"),
    ("cards: a saved card's key stays in memory", CARDS, "            return byteArrayOf(FORM) + wrapped + nonce + content(Cipher.ENCRYPT_MODE, secret, nonce, saved).doFinal(plain)\n        } finally {\n            secret.fill(0)\n", "            return byteArrayOf(FORM) + wrapped + nonce + content(Cipher.ENCRYPT_MODE, secret, nonce, saved).doFinal(plain)\n        } finally {\n"),
    ("cards: a filled card stays in memory", CARDS, "            return card\n        } finally {\n            secret.fill(0)\n            plain.fill(0)", "            return card\n        } finally {\n            secret.fill(0)"),
    ("cards: a filled card's key stays in memory", CARDS, "            return card\n        } finally {\n            secret.fill(0)\n", "            return card\n        } finally {\n"),
    ("cards: the name is not bound", CARDS, "        updateAAD(nameOf(saved).encodeToByteArray())\n", ""),
    ("cards: any form is asked for", CARDS, " || bytes[0] != FORM", ""),
    ("cards: a file without its tag is asked for", CARDS, "bytes.size < 1 + WRAPPED + NONCE + TAG", "bytes.size < 1 + WRAPPED + NONCE"),
    ("cards: a short key opens", CARDS, "            if (secret.size != KEY) throw AutoFillFailure(Reason.Store)\n", ""),
    ("cards: the brand is lost", CARDS, 'CardBrand.entries.firstOrNull { it.id == text("brand") } ?: CardBrand.Unknown', "CardBrand.Unknown"),
    ("cards: an error tells its text", CARDS, "throw AutoFillFailure(Reason.Store)\n                }\n", "throw IOException(\"4242\")\n                }\n"),
]
TESTS = {ADDRESSES: ["AutoFillAddressesTests"], CARDS: ["CardStoreTests"]}

if __name__ == "__main__":
    sys.exit(mutants.main("autofill-store-mutants", BREAKS, TESTS, module="core/storage", only=sorted({name for names in TESTS.values() for name in names})))
