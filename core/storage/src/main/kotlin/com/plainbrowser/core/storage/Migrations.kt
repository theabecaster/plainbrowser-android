package com.plainbrowser.core.storage

import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.Migrator

/**
 * Every migration in its order. They are only added at the end: never change, rename or move one that has shipped.
 *
 * A migration of the iPhone after `v21.archiveOneWeek` is copied under its own name (`v22.…`). One of Android's own begins with `android.`
 * and counts by itself, so the two never take each other's number (docs/plan/04, D7). Each runs in one transaction: a phone that dies in it
 * finds the database as it was, and the next start runs it again.
 */
internal fun registerMigrations(migrator: Migrator) = migrator.run {
    register("android.baseline.v21", ::createBaseline)
    register("android.1.tables", ::createAndroidTables)
    register("android.2.privateTabs", ::createPrivateTabs)
}

/**
 * Where each private tab is: its window, and the number of the sealed file that holds it (D8). Random ids and a number: what the tab is stands in the file alone.
 * The iPhone's database knows nothing of private tabs.
 */
private fun createPrivateTabs(db: Database) =
    db.execute("""CREATE TABLE "androidPrivateTab" ("tabID" TEXT PRIMARY KEY NOT NULL, "windowID" TEXT NOT NULL, "file" INTEGER NOT NULL)""")

/** All databases have the same tables, as on iOS. In a profile's, those of the tabs and the last five stay empty. */
private fun createAndroidTables(db: Database) {
    // What the iPhone keeps in its defaults: hints and tips that were shown, with the moment where it counts (D8).
    db.execute("""CREATE TABLE "androidHints" ("name" TEXT PRIMARY KEY NOT NULL, "value" TEXT NOT NULL, "date" DATETIME)""")
    // The windows whose task is missing. Nothing but the id: it says nothing about private tabs (D8).
    db.execute("""CREATE TABLE "androidWindowWithoutTask" ("windowID" TEXT PRIMARY KEY NOT NULL)""")
    // A tab's post, as JSON, and whether it or the full site is the tab's page. INSERT OR REPLACE gives
    // a new number, so the lowest is the one noted longest ago.
    db.execute(
        """CREATE TABLE "androidPostFrame" ("number" INTEGER PRIMARY KEY AUTOINCREMENT, "tabID" TEXT NOT NULL UNIQUE, """ +
            """"post" TEXT NOT NULL, "showsPost" BOOLEAN NOT NULL)""",
    )
    // The chat message that a tab's post was opened from. Sign Out empties this one alone.
    db.execute("""CREATE TABLE "androidPostOpener" ("tabID" TEXT PRIMARY KEY NOT NULL, "conversationID" TEXT NOT NULL, "messageID" TEXT NOT NULL)""")
    // An address of AutoFill, its fields as JSON (D13).
    db.execute("""CREATE TABLE "androidAddress" ("id" TEXT PRIMARY KEY NOT NULL, "fields" TEXT NOT NULL, "changedAt" DATETIME NOT NULL)""")
}
