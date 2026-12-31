package com.plainbrowser.core.browsercore

/**
 * Where the sentences of a text end, as the iPhone's Foundation cuts them: Unicode's rules for sentences (UAX #29, revision 47) and then the list of
 * abbreviations after which no sentence ends. Kotlin on the JVM has other breaks than the phone, so the rules are written out here and give the same
 * answer everywhere.
 *
 * It takes text in one line: a line break is only another piece of white space.
 */
internal class SentenceBreaks private constructor(abbreviations: List<String>) {
    private val abbreviations = abbreviations.toSet()
    private val longest = abbreviations.maxOf { it.length }

    /** The sentences of [text] with the white space after them. Nothing is left out. */
    fun cut(text: String): List<String> {
        val sentences = ArrayList<String>()
        var start = 0
        for (end in ends(text)) {
            if (end < text.length && isAfterAbbreviation(text, end)) continue
            sentences += text.substring(start, end)
            start = end
        }
        return sentences
    }

    /** The places after which Unicode's rules begin a new sentence, and the end of the text. */
    private fun ends(text: String): List<Int> {
        // Marks and invisible signs belong to the sign before them.
        val places = ArrayList<Int>(text.length + 1)
        val kinds = ArrayList<Kind>(text.length)
        var at = 0
        while (at < text.length) {
            val point = text.codePointAt(at)
            val kind = Kind.of(point)
            if (kind != Kind.Mark || kinds.isEmpty()) {
                places += at
                kinds += kind
            }
            at += Character.charCount(point)
        }
        places += text.length

        val found = ArrayList<Int>()
        for (mark in kinds.indices) {
            val isPeriod = kinds[mark] == Kind.Period
            if (!isPeriod && kinds[mark] != Kind.End) continue
            var next = mark + 1
            if (isPeriod && next < kinds.size) {
                if (kinds[next] == Kind.Digit) continue
                if (kinds[next] == Kind.Capital && mark > 0 && (kinds[mark - 1] == Kind.Small || kinds[mark - 1] == Kind.Capital)) continue
            }
            while (next < kinds.size && kinds[next] == Kind.Closing) next++
            while (next < kinds.size && kinds[next] == Kind.Space) next++
            if (next == kinds.size) break
            if (kinds[next] == Kind.Going || kinds[next] == Kind.Period || kinds[next] == Kind.End) continue
            // After a period a small letter goes on with the sentence, whatever signs and digits stand before it.
            if (isPeriod) {
                var letter = next
                while (letter < kinds.size && !kinds[letter].isLetterOrMark) letter++
                if (letter < kinds.size && kinds[letter] == Kind.Small) continue
            }
            found += places[next]
        }
        if (text.isNotEmpty()) found += text.length
        return found
    }

    /**
     * Whether the text before [end], one space aside, ends with an abbreviation. Only the longest one counts, and only where no letter stands before
     * it: "J.K." ends no sentence, "UNESCO." does although "O." is on the list.
     */
    private fun isAfterAbbreviation(text: String, end: Int): Boolean {
        val last = if (text[end - 1] == ' ') end - 1 else end
        val start = (maxOf(0, last - longest) until last).firstOrNull { text.substring(it, last) in abbreviations } ?: return false
        return start == 0 || !Character.isLetter(text.codePointBefore(start))
    }

    private enum class Kind(val isLetterOrMark: Boolean = false) {
        Mark, Space, Small(true), Capital(true), Letter(true), Digit, Period(true), End(true), Closing, Going, Other;

        companion object {
            fun of(point: Int): Kind {
                if (point < ascii.size) return ascii[point]
                val type = Character.getType(point).toByte()
                return when {
                    point in periods -> Period
                    point in ends -> End
                    point in closings -> Closing
                    point in goings -> Going
                    point in 0x600..0x605 || point == 0x6DD || point == 0x8E2 || point == 0x110BD || point == 0x110CD -> Digit
                    point == 0x66B || point == 0x66C || point == 0x19DA -> Digit
                    type == Character.FORMAT || type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK || type == Character.COMBINING_SPACING_MARK -> Mark
                    point == 0xFF9E || point == 0xFF9F -> Mark
                    isSwiftWhitespace(point.toChar()) && point < 0x10000 -> Space
                    // Two signs of Hebrew and of phonetics, and Georgian, whose two alphabets are not a small and a capital one.
                    point == 0x5F3 || point == 0x295 || point in 0x10D0..0x10FF && point != 0x10FC || point in 0x1C90..0x1CBF -> if (point == 0x10FB) Other else Letter
                    Character.isLowerCase(point) -> Small
                    Character.isUpperCase(point) || Character.isTitleCase(point) -> Capital
                    Character.isAlphabetic(point) -> Letter
                    type == Character.DECIMAL_DIGIT_NUMBER -> Digit
                    else -> Other
                }
            }

            private val ascii = Array(128) { point ->
                when (point.toChar()) {
                    in 'a'..'z' -> Small
                    in 'A'..'Z' -> Capital
                    in '0'..'9' -> Digit
                    '.' -> Period
                    '!', '?' -> End
                    '"', '\'', '(', ')', '[', ']', '{', '}' -> Closing
                    ',', '-', ':', ';' -> Going
                    ' ', in '\t'..'\r' -> Space
                    else -> Other
                }
            }

            /** @param text ranges of code points, in order. */
            private class Signs(text: String) {
                private val bounds = text.split(' ').flatMap { range -> listOf(range.substringBefore('-'), range.substringAfter('-')) }.map { it.toInt(16) }.toIntArray()

                operator fun contains(point: Int): Boolean {
                    val at = bounds.binarySearch(point)
                    // Between the two ends of a range the search ends at an odd place.
                    return at >= 0 || -at - 1 and 1 == 1
                }
            }

            // Unicode 17's Sentence_Break: ATerm, STerm, Close and SContinue.
            private val periods = Signs("2E 2024 FE52 FF0E")
            private val ends = Signs(
                "21 3F 589 61D-61F 6D4 700-702 7F9 837 839 83D-83E 964-965 104A-104B 1362 1367-1368 166E 1735-1736 17D4-17D5 1803 " +
                "1809 1944-1945 1AA8-1AAB 1B4E-1B4F 1B5A-1B5B 1B5E-1B5F 1B7D-1B7F 1C3B-1C3C 1C7E-1C7F 203C-203D 2047-2049 2CF9-2CFB " +
                "2E2E 2E3C 2E53-2E54 3002 A4FF A60E-A60F A6F3 A6F7 A876-A877 A8CE-A8CF A92F A9C8-A9C9 AA5D-AA5F AAF0-AAF1 ABEB FE12 " +
                "FE15-FE16 FE56-FE57 FF01 FF1F FF61 10A56-10A57 10F55-10F59 10F86-10F89 11047-11048 110BE-110C1 11141-11143 " +
                "111C5-111C6 111CD 111DE-111DF 11238-11239 1123B-1123C 112A9 113D4-113D5 1144B-1144C 115C2-115C3 115C9-115D7 " +
                "11641-11642 1173C-1173E 11944 11946 11A42-11A43 11A9B-11A9C 11C41-11C42 11EF7-11EF8 11F43-11F44 16A6E-16A6F 16AF5 " +
                "16B37-16B38 16B44 16D6E-16D6F 16E98 1BC9F 1DA88",
            )
            private val closings = Signs(
                "22 27-29 5B 5D 7B 7D AB BB F3A-F3D 169B-169C 2018-201F 2039-203A 2045-2046 207D-207E 208D-208E 2308-230B 2329-232A " +
                "275B-2760 2768-2775 27C5-27C6 27E6-27EF 2983-2998 29D8-29DB 29FC-29FD 2E00-2E0D 2E1C-2E1D 2E20-2E29 2E42 2E55-2E5C " +
                "3008-3011 3014-301B 301D-301F FD3E-FD3F FE17-FE18 FE35-FE44 FE47-FE48 FE59-FE5E FF08-FF09 FF3B FF3D FF5B FF5D " +
                "FF5F-FF60 FF62-FF63 1F676-1F678",
            )
            private val goings = Signs(
                "2C-2D 3A-3B 37E 55D 60C-60D 7F8 1802 1808 2013-2014 3001 FE10-FE11 FE13-FE14 FE31-FE32 FE50-FE51 FE54-FE55 FE58 FE63 " +
                "FF0C-FF0D FF1A-FF1B FF64",
            )
        }
    }

    companion object {
        /** @param language the language of Plain itself ("en", "es", "es-MX"), as on the iPhone; not that of the text. */
        fun of(language: String): SentenceBreaks = if (PageLanguage.key(language) == "es") spanish else english

        private fun from(words: String) = SentenceBreaks(words.split(' ').map { it.replace('_', ' ') })

        // The lists of Unicode's CLDR 48 ("ss=standard"), which the iPhone uses. A "_" stands for a space.
        private val english = from(
            "A. A.D. A.M. A.S. AA. AB. AD. Abs. Act. Adj. Adv. All. Alt. Approx. As. Aug. B. B.V. By. C.F. C.O.D. Cap. Capt. Card. Col. " +
                "Comm. Conn. Cont. D. D.A. D.C. DC. Dec. Def. Dept. Diff. Do. Dr. E. E.G. E.g. Ed. Est. Etc. Ex. Exec. F. Feb. Fn. Fri. G. " +
                "Gb. Go. Hat. Hon.B.A. Hz. I. I.D. I.E. I.T. I.e. Id. In. Is. J.B. J.D. J.K. Jam. Jan. Job. Joe. Jun. K. K.R. Kb. L. L.A. " +
                "L.P. Lev. Lib. Link. Long. Lt. Lt.Cdr. M. M.I.T. M.R. M.T. MR. Maj. Mar. Mart. Mb. Md. Mgr. Min. Misc. Mr. Mrs. Ms. Mt. N.V. " +
                "N.Y. Nov. Nr. Num. O. OK. Ok. On. Op. Or. Org. P.M. P.O. P.V. PC. PP. Ph.D. Phys. Pro. Prof. Pvt. Q. R.L. R.T. Rep. Rev. S. " +
                "S.A. S.A.R. S.E. S.p.A. Sep. Sept. Sgt. Sq. T. To. U. U.S. U.S.A. U.S.C. Up. VS. Var. X. Yr. Z. a.m. e.g. exec. i.e. pp. vs.",
        )
        private val spanish = from(
            "A.C. AA. All. Ant. Av. Avda. Bien. C. C.P. C.S. C.V. CA. Col. Comm. Corp. Cía. D. DC. Da. Desc. Desv. Dr. Dra. Drs. Dto. Dª. " +
                "Dña. Em. Emm. Exc. Excma. Excmas. Excmo. Excmos. Exma. Exmas. Exmo. Exmos. FF.CC. Fabric. Fr. H.P. Id. Ilma. Ilmas. Ilmo. " +
                "Ilmos. Inc. JJ.OO. K. Kit. Korn. L. Lcda. Lcdo. Lda. Ldo. Lic. Ltd. Ltda. Ltdo. M. MM. Mons. Mr. Mrs. O.M. PP. R.D. R.U. " +
                "RAM. RR.HH. Rdo. Rdos. Reg. Rev. Rol. Rvdmo. Rvdmos. Rvdo. Rvdos. SA. SS.AA. SS.MM. Sdad. Seg. Sol. Sr. Sra. Sras. Sres. " +
                "Srta. Srtas. Sta. Sto. Trab. U.S. U.S.A. Var. Vda. a._C. a._e._c. abr. afma. afmas. afmo. afmos. ago. bco. bol. c/c. cap. " +
                "cf. cfr. col. d._C. depto. deptos. dic. doc. dom. dpto. dptos. dtor. e._c. e.g. ed. ej. ene. feb. fig. figs. fund. hnos. " +
                "jue. jul. jun. licda. licdo. lun. mar. may. mié. ms. mss. mtro. nov. ntra. ntro. oct. p.ej. prof. prov. sept. sras. sres. " +
                "srs. ss. sáb. trad. v.gr. vid. vie. vs.",
        )
    }
}
