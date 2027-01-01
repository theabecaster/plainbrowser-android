package com.plainbrowser.ui.shell

/** A row as the list knows it: what it shows, and at which place of the list, 0 being the best. */
internal data class RowPlace(val identity: String, val place: Int)

/**
 * How the search's list goes from the rows on the screen to the next ones (iOS: `SearchSheet.update`). Nothing slides while someone types: only what stays at its place keeps
 * its row, and what changes place fades out where it was while another row fades in where it is now.
 *
 * @property rows for each place of the next list, the row that shows it already, on the screen or still on its way out; null for a new one
 * @property leaves the shown rows that fade out where they stand
 */
internal class RowTurn<Row>(val rows: List<Row?>, val leaves: List<Row>, val goesToTop: Boolean, val fadesIn: Boolean) {
    companion object {
        /**
         * @param leaving the rows that still fade out
         * @param isMoved what stands over the rows came or went: each place of the list is elsewhere on the screen now, so none stays
         * @param closesGap a row was closed by its own button: those under it keep their rows, to move up
         */
        fun <Row> of(next: List<String>, shown: List<Row>, leaving: List<Row>, isMoved: Boolean = false, closesGap: Boolean = false, at: (Row) -> RowPlace): RowTurn<Row> {
            val here = shown.associateBy(at)
            val going = leaving.associateBy(at)
            val rows = when {
                isMoved -> next.map { null }
                closesGap -> shown.associateBy { at(it).identity }.let { all -> next.map(all::get) }
                else -> next.mapIndexed { place, identity -> RowPlace(identity, place).let { here[it] ?: going[it] } }
            }
            val stay = rows.filterNotNullTo(HashSet())
            return RowTurn(
                rows, shown.filter { it !in stay },
                goesToTop = next.firstOrNull() != shown.firstOrNull()?.let { at(it).identity },
                // Into an empty list they come at once, to be read on the key's own frame: there is no text to fade from.
                fadesIn = shown.isNotEmpty() || leaving.isNotEmpty(),
            )
        }
    }
}
