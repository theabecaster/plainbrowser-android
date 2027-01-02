package com.plainbrowser.ui.designsystem

import android.content.Context
import android.graphics.drawable.Drawable
import android.util.TypedValue

/**
 * Plain's glyphs: one symbol for each meaning, and one meaning for each symbol. The meanings, the rules and [symbol], the name of the iPhone's
 * drawing, are the iPhone's; the drawings are Material Symbols and Plain's own marks (scripts/glyphs.tsv, docs/plan/03, TD-041). The same action shows
 * the same symbol in a menu, a swipe, a button and a row.
 *
 * Outline for an action, filled for a state shown on content. An action and the state it leaves are two cases ([Mute] and [Muted]).
 */
enum class Glyph(val symbol: String, private val regular: Int, private val semibold: Int = 0, private val mark: Mark? = null, private val button: Int = 0) {
    // --- Plain's identity marks (the shell's; listed so nothing else takes them) ---

    /** Private browsing, an action toward it: Plain's P with its eye closed ("Plain isn't looking"). Taken: never Block, never a content blocker, never Hide. */
    PrivateBrowsing("plain.private", R.drawable.glyph_private_browsing, R.drawable.glyph_private_browsing_semibold,
        Mark(R.drawable.glyph_private_browsing_small, R.drawable.glyph_private_browsing_semibold_small, R.drawable.glyph_private_browsing_large, R.drawable.glyph_private_browsing_semibold_large)),
    /** The reader (Show Reader, the side pane's Reader, the pill's short Reader lead). */
    Reader("doc.plaintext", R.drawable.glyph_reader, button = R.drawable.glyph_reader_button),
    /** Post View, Plain's own view of a social post (the pill's short Post View lead). */
    PostView("play.rectangle.on.rectangle", R.drawable.glyph_post_view),
    /** A translated page (Translate Page, the pill's short Translated lead). */
    Translate("translate", R.drawable.glyph_translate, button = R.drawable.glyph_translate_button),
    /** Not secure: the connection (the pill's short Not Secure lead). */
    Insecure("exclamationmark.triangle", R.drawable.glyph_insecure),
    /** Private browsing as a state (the private glass, a private card). */
    PrivateMark("plain.private.fill", R.drawable.glyph_private_mark, R.drawable.glyph_private_mark_semibold,
        Mark(R.drawable.glyph_private_mark_small, R.drawable.glyph_private_mark_semibold_small, R.drawable.glyph_private_mark_large, R.drawable.glyph_private_mark_semibold_large)),
    /** Leaving private browsing: the eye opens again. */
    LeavePrivate("plain.private.leave", R.drawable.glyph_leave_private, R.drawable.glyph_leave_private_semibold,
        Mark(R.drawable.glyph_leave_private_small, R.drawable.glyph_leave_private_semibold_small, R.drawable.glyph_leave_private_large, R.drawable.glyph_leave_private_semibold_large)),
    /** Content blocking (the page menu's toggle, the privacy report). */
    ContentBlocking("shield.lefthalf.filled", R.drawable.glyph_content_blocking),
    /** Open Blocked Pages: a site whose blocked pages the user chose to open. */
    OpenBlockedPages("shield.slash", R.drawable.glyph_open_blocked_pages),
    /** Pop-ups: a window a page opens over itself (the notice's Allow Pop-ups, Site Settings). */
    Popups("rectangle.on.rectangle.angled", R.drawable.glyph_popups),
    /** Frameless: the page alone on screen. Its four corner brackets are the icon's flight too. */
    Frameless("viewfinder", R.drawable.glyph_frameless, button = R.drawable.glyph_frameless_button),

    // --- Actions on a message, a link or a page (menus, swipes, buttons) ---

    Reply("arrowshape.turn.up.left", R.drawable.glyph_reply),
    Copy("doc.on.doc", R.drawable.glyph_copy),
    CopyLink("link", R.drawable.glyph_copy_link, button = R.drawable.glyph_copy_link_button),
    /** The field's Copy Link for a moment after it copied, the row of a list that is chosen, and Done in the tab gallery. */
    Copied("checkmark", R.drawable.glyph_copied, R.drawable.glyph_copied_semibold, button = R.drawable.glyph_copied_button),
    Share("square.and.arrow.up", R.drawable.glyph_share, button = R.drawable.glyph_share_button),
    /** Save to Photos or Files (the media viewer's Save). */
    Save("square.and.arrow.down", R.drawable.glyph_save),
    /** Files: attach from or open in the Files app. */
    Files("folder", R.drawable.glyph_files),
    /** Open in a tab (History, Archive, Reading List, Favorites, a message's card). */
    Open("arrow.up.forward.app", R.drawable.glyph_open),
    Edit("pencil", R.drawable.glyph_edit),
    Delete("trash", R.drawable.glyph_delete),
    /** Take back a message that left (Messages' Undo Send). */
    Unsend("arrow.uturn.backward.circle", R.drawable.glyph_unsend),
    /** Try again, reload a part of a screen. */
    Retry("arrow.clockwise", R.drawable.glyph_retry, R.drawable.glyph_retry_semibold, button = R.drawable.glyph_retry_button),
    Report("flag", R.drawable.glyph_report),
    /** Block a person. `nosign`, not `hand.raised`: that was private browsing until 2026-12-22. */
    Block("nosign", R.drawable.glyph_block),
    Unblock("person.crop.circle.badge.checkmark", R.drawable.glyph_unblock),
    /** Turn a conversation's notifications off for a while (an action). */
    Mute("bell.slash", R.drawable.glyph_mute),
    /** Notifications on: Unmute, the Notifications row. */
    Notifications("bell", R.drawable.glyph_notifications),
    Pin("pin", R.drawable.glyph_pin),
    Unpin("pin.slash", R.drawable.glyph_unpin),
    MarkUnread("message.badge", R.drawable.glyph_mark_unread),
    MarkRead("message", R.drawable.glyph_mark_read),
    /** Send a page or a comment into Messages, from outside a conversation. */
    SendInPlain("paperplane", R.drawable.glyph_send_in_plain, button = R.drawable.glyph_send_in_plain_button),

    // --- Controls ---

    /** Send in a composer (Messages and Site Comments), drawn on an ink plate (`GlyphSize.plate`). */
    Send("arrow.up", R.drawable.glyph_send, R.drawable.glyph_send_semibold),
    /** Go on from a field (Find a handle, the email's next step): accent, hierarchical. */
    Submit("arrow.forward.circle.fill", R.drawable.glyph_submit),
    Back("chevron.backward", R.drawable.glyph_back, R.drawable.glyph_back_semibold, button = R.drawable.glyph_back_button),
    /** A row that opens another screen. */
    Disclosure("chevron.forward", R.drawable.glyph_disclosure, R.drawable.glyph_disclosure_semibold, button = R.drawable.glyph_disclosure_button),
    /** A section that opens in place (rotated a half turn when open, never swapped). */
    Expand("chevron.down", R.drawable.glyph_expand, R.drawable.glyph_expand_semibold),
    /** Behind a value that is picked from a menu. */
    Choose("chevron.up.chevron.down", R.drawable.glyph_choose),
    /** Close a sheet or a card (a tab card's ×). */
    Close("xmark", R.drawable.glyph_close, R.drawable.glyph_close_semibold),
    /** End something that rides above a field (a reply, a link's card, a line): secondary. */
    Dismiss("xmark.circle.fill", R.drawable.glyph_dismiss),
    NewMessage("square.and.pencil", R.drawable.glyph_new_message, R.drawable.glyph_new_message_semibold),
    /** A row's or a page's menu of more actions. */
    More("ellipsis", R.drawable.glyph_more, R.drawable.glyph_more_semibold),
    /** The user's own code, to show to a friend. */
    MyCode("qrcode", R.drawable.glyph_my_code),
    /** Scan a friend's code with the camera. */
    ScanCode("qrcode.viewfinder", R.drawable.glyph_scan_code),
    Search("magnifyingglass", R.drawable.glyph_search, R.drawable.glyph_search_semibold),
    /** Yes: picked in a list of choices, a field that is right (a handle that is free), a step done (a report sent). Accent. Its empty state is [Unchecked]. */
    Checked("checkmark.circle.fill", R.drawable.glyph_checked),
    Unchecked("circle", R.drawable.glyph_unchecked),

    // --- States shown on content (filled) ---

    /** A message that did not leave: Coral. */
    NotSent("exclamationmark.circle.fill", R.drawable.glyph_not_sent),
    /** A message waiting to send (offline, or held until the other person accepts a request). Clock means only this. */
    Waiting("clock", R.drawable.glyph_waiting, button = R.drawable.glyph_waiting_button),
    Muted("bell.slash.fill", R.drawable.glyph_muted),
    Pinned("pin.fill", R.drawable.glyph_pinned),
    /** A person's safety key changed, waiting for Accept. */
    KeyChanged("person.badge.key.fill", R.drawable.glyph_key_changed),
    Offline("wifi.slash", R.drawable.glyph_offline),
    /** A verified person, beside their name: accent. Means only this. */
    Verified("checkmark.seal.fill", R.drawable.glyph_verified),
    /** A group with an unread mention of the user or reply to them (the list row's mark; group mentions). */
    Mention("at", R.drawable.glyph_mention),
    /** The same, as a pinned avatar's corner mark: filled, a state on content. */
    Mentioned("at.circle.fill", R.drawable.glyph_mentioned),

    // --- Places and people ---

    Messages("bubble.left.and.bubble.right", R.drawable.glyph_messages),
    /** Messages on screen: the pill's glyph while the pane or the surface shows it. */
    MessagesShown("bubble.left.and.bubble.right.fill", R.drawable.glyph_messages_shown),
    SiteComments("text.bubble", R.drawable.glyph_site_comments, button = R.drawable.glyph_site_comments_button),
    Passport("person.crop.circle", R.drawable.glyph_passport),
    AddFriend("person.badge.plus", R.drawable.glyph_add_friend, R.drawable.glyph_add_friend_semibold),
    /** Friend requests waiting for an answer. */
    Requests("person.crop.circle.badge.questionmark", R.drawable.glyph_requests),
    /** A group: its avatar with no picture (filled) and New Group. */
    Group("person.2.fill", R.drawable.glyph_group),
    Nearby("person.wave.2", R.drawable.glyph_nearby),
    /** Looking for people nearby (animated only while looking). */
    Looking("dot.radiowaves.left.and.right", R.drawable.glyph_looking),
    Photo("photo", R.drawable.glyph_photo),
    /** A grid of photos folding back into its stack. */
    Stack("rectangle.stack", R.drawable.glyph_stack),
    Camera("camera", R.drawable.glyph_camera),
    Play("play.fill", R.drawable.glyph_play, R.drawable.glyph_play_semibold),

    // --- Listen to Page ---

    /** Listen to Page: the page sheet's row (the action) and the pill's glyph while the voice is paused (in the ink). Not `speaker.wave.2`: that is the intro's music. Headphones read as "listen" with or without them. */
    Listen("headphones", R.drawable.glyph_listen, button = R.drawable.glyph_listen_button),
    /** The pill's Listen glyph while the voice speaks: the same headphones on a filled disc in the accent, so playing and paused differ in shape as well as color (dark mode, color blindness). */
    ListenPlaying("headphones.circle.fill", R.drawable.glyph_listen_playing),

    // --- AutoFill ---

    /** A saved address (contact details for forms): the suggestion over the keyboard and Settings > AutoFill. Not [Passport]: that is the user's Plain profile. */
    Address("person.text.rectangle", R.drawable.glyph_address),
    /** A saved payment card. */
    Card("creditcard", R.drawable.glyph_card),
    /** Read a card with the camera. */
    ScanCard("creditcard.viewfinder", R.drawable.glyph_scan_card),

    // --- Notices (moderation notices and appeals) ---

    /** The Passport's Notices row: a letter from Plain, opened. Not `bell` (notifications) and not a warning sign: most entries are answers, reversals or a report's outcome. */
    Notices("envelope.open", R.drawable.glyph_notices),
    /** A decision reversed: the comment or the account is back. */
    Reversed("checkmark.circle", R.drawable.glyph_reversed),

    // --- The locked private tabs ---

    /** On the button that asks for the phone's owner. */
    Unlock("lock.fill", R.drawable.glyph_unlock),

    // --- The page sheet (the iPhone names these where it shows them) ---

    /** The page sheet's Stop, beside Copy Link. The pill's is [Close]. */
    StopLoading("stop.circle", R.drawable.glyph_stop_loading, button = R.drawable.glyph_stop_loading_button),
    FindOnPage("doc.text.magnifyingglass", R.drawable.glyph_find_on_page, button = R.drawable.glyph_find_on_page_button),
    Summarize("text.line.3.summary", R.drawable.glyph_summarize, button = R.drawable.glyph_summarize_button),
    Favorite("star", R.drawable.glyph_favorite, button = R.drawable.glyph_favorite_button),
    /** The page is a favorite. */
    Favorited("star.fill", R.drawable.glyph_favorited),
    /** The place, not the page's star. */
    Favorites("star.square.on.square", R.drawable.glyph_favorites, button = R.drawable.glyph_favorites_button),
    /** Read Later and the Reading List. */
    ReadLater("eyeglasses", R.drawable.glyph_read_later, button = R.drawable.glyph_read_later_button),
    Packages("shippingbox", R.drawable.glyph_packages, button = R.drawable.glyph_packages_button),
    SiteSettings("slider.horizontal.3", R.drawable.glyph_site_settings, button = R.drawable.glyph_site_settings_button),
    SavePdf("arrow.down.doc", R.drawable.glyph_save_pdf, button = R.drawable.glyph_save_pdf_button),
    SwapPanes("arrow.left.arrow.right", R.drawable.glyph_swap_panes, button = R.drawable.glyph_swap_panes_button),
    ClosePane("xmark.rectangle.portrait", R.drawable.glyph_close_pane, button = R.drawable.glyph_close_pane_button),
    OtherPane("rectangle.split.2x1", R.drawable.glyph_other_pane, button = R.drawable.glyph_other_pane_button),
    SidePane("sidebar.trailing", R.drawable.glyph_side_pane, button = R.drawable.glyph_side_pane_button),
    OtherWindows("macwindow.on.rectangle", R.drawable.glyph_other_windows, button = R.drawable.glyph_other_windows_button),
    Downloads("arrow.down.circle", R.drawable.glyph_downloads, button = R.drawable.glyph_downloads_button),
    NewTab("plus", R.drawable.glyph_new_tab, R.drawable.glyph_new_tab_semibold, button = R.drawable.glyph_new_tab_button),
    AllTabs("square.grid.2x2", R.drawable.glyph_all_tabs, button = R.drawable.glyph_all_tabs_button),
    PreviousTab("chevron.backward.square", R.drawable.glyph_previous_tab),
    NextTab("chevron.forward.square", R.drawable.glyph_next_tab),
    Settings("gearshape", R.drawable.glyph_settings, button = R.drawable.glyph_settings_button),

    // --- Site Settings ---

    ZoomOut("minus.magnifyingglass", R.drawable.glyph_zoom_out),
    /** The page's zoom itself, with its percentage. */
    TextSize("textformat.size", R.drawable.glyph_text_size),
    ZoomIn("plus.magnifyingglass", R.drawable.glyph_zoom_in),
    /** Hide Distracting Items. An eye alone, without Plain's P, is about what the page shows. */
    HideItems("eye.slash", R.drawable.glyph_hide_items),
    ShowItems("eye", R.drawable.glyph_show_items),
    DesktopSite("desktopcomputer", R.drawable.glyph_desktop_site),
    PrivacyReport("checkmark.shield", R.drawable.glyph_privacy_report),
    CookieBanners("bubble.left.and.exclamationmark.bubble.right", R.drawable.glyph_cookie_banners),
    Microphone("mic", R.drawable.glyph_microphone),
    /** The search field's microphone while it listens. */
    Dictating("mic.fill", R.drawable.glyph_dictating),
    Location("location", R.drawable.glyph_location),
    /** The three page appearances, the same in the pill and in the menus. */
    DarkPage("moon.fill", R.drawable.glyph_dark_page),
    LightPage("sun.max.fill", R.drawable.glyph_light_page),
    PageAsMade("circle.slash", R.drawable.glyph_page_as_made),
    /** The setting itself: its row in Settings and its suggestion. */
    PageAppearance("circle.lefthalf.filled", R.drawable.glyph_page_appearance),

    // --- The search field's rows (the iPhone names it where it shows it) ---

    /** A tab that is open already. Also Use for All Sites, as on the iPhone. */
    OpenTab("square.on.square", R.drawable.glyph_open_tab),

    // --- The share sheet ---

    /** Words that another app shares, beside [CopyLink] for a link. */
    SharedText("text.quote", R.drawable.glyph_shared_text),

    // --- The Downloads list: what a file is, and how its download ended ---

    /** A file whose kind has no drawing of its own. */
    File("doc", R.drawable.glyph_file),
    PdfFile("doc.richtext", R.drawable.glyph_pdf_file),
    FilmFile("film", R.drawable.glyph_film_file),
    AudioFile("music.note", R.drawable.glyph_audio_file),
    ArchiveFile("doc.zipper", R.drawable.glyph_archive_file),
    /** A download that failed. */
    DidNotCome("exclamationmark.circle", R.drawable.glyph_did_not_come),
    /** A download that the person ended. */
    Cancelled("xmark.circle", R.drawable.glyph_cancelled),
    /** The button at the end of a download's row, the twin of [Dismiss] there. */
    RetryDownload("arrow.clockwise.circle.fill", R.drawable.glyph_retry_download),

    // --- The tab gallery ---

    ReopenTab("arrow.uturn.backward", R.drawable.glyph_reopen_tab),
    CloseOtherTabs("xmark.rectangle", R.drawable.glyph_close_other_tabs),
    CloseAllTabs("xmark.square", R.drawable.glyph_close_all_tabs),
    /** Nothing is there to go back to yet: the empty field of a first start. */
    FirstPages("binoculars", R.drawable.glyph_first_pages),
    /** In the place of a site's letter, for an address without a host. */
    Website("globe", R.drawable.glyph_website),

    // --- Settings ---

    /** Plain's own colours. A page's are [DarkPage] and its two others. */
    Appearance("paintpalette", R.drawable.glyph_appearance),
    About("info.circle", R.drawable.glyph_about),
    /** At a row's end: it leaves the sheet for a page. */
    Leaves("arrow.up.right", R.drawable.glyph_leaves),

    /** In Find on Page's bar, beside [Expand] for the next one. */
    FindPrevious("chevron.up", R.drawable.glyph_find_previous),
    ;

    /** The drawing for [size]. Glyphs with no heavier drawing are not used where one is asked for. The page sheet's are larger, and have finer lines for their size. */
    fun drawable(size: GlyphSize): Int {
        val isSemibold = size.isSemibold && semibold != 0
        if (size.scale == GlyphScale.Button && button != 0) return button
        return when (size.scale.takeIf { mark != null }) {
            GlyphScale.Small -> if (isSemibold) mark!!.semiboldSmall else mark!!.small
            GlyphScale.Large, GlyphScale.Button -> if (isSemibold) mark!!.semiboldLarge else mark!!.large
            else -> if (isSemibold) semibold else regular
        }
    }

    /**
     * Black, 24 dp: tint it with a role of [Palette] and give it the bounds of [size]. An arrow points the way the context's language is read;
     * a view that draws it by itself hands on its own direction in `onRtlPropertiesChanged`, as an `ImageView` does.
     */
    fun load(context: Context, size: GlyphSize): Drawable = checkNotNull(context.getDrawable(drawable(size))).mutate().apply {
        layoutDirection = context.resources.configuration.layoutDirection
    }

    /** Plain's own marks have, as the iPhone's symbols do, a drawing for each scale: smaller ones have thicker lines for their size. */
    private class Mark(val small: Int, val semiboldSmall: Int, val large: Int, val semiboldLarge: Int)
}

/**
 * SF Symbols come in three scales; medium is the text's own (Brand/tools/gen_private_symbol.swift has the numbers). [Button] is large as the iPhone's page sheet
 * shows it, measured there: a regular sign of a text style is a little smaller than the bars' signs in the same scale.
 */
internal enum class GlyphScale(val share: Float) { Small(1f / 1.264f), Medium(1f), Button(1.222f), Large(1.61f / 1.264f) }

/**
 * How big a glyph is drawn, by where it sits: its square box. An SF Symbol of a text size fills what a Material symbol fills in a box of 24/17 of
 * that size. Beside text it grows as that text does, on a plate not at all: first the text's size in pixels, then the box and the scale.
 * The other way round Android would take the box for larger text, which it lets grow less.
 */
class GlyphSize internal constructor(internal val textSize: Float, internal val scale: GlyphScale, val isSemibold: Boolean, internal val growsWithText: Boolean = true, private val most: Float = Float.MAX_VALUE, private val least: Float = textSize) {
    /** The side of the box. */
    fun pixels(context: Context): Int {
        val metrics = context.resources.displayMetrics
        if (most < Float.MAX_VALUE) return box(text(context) * metrics.density)
        return box(TypedValue.applyDimension(if (growsWithText) TypedValue.COMPLEX_UNIT_SP else TypedValue.COMPLEX_UNIT_DIP, textSize, metrics))
    }

    /** The text beside it that it is drawn for, in dp. */
    internal fun text(context: Context): Float {
        val metrics = context.resources.displayMetrics
        return held(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, textSize, metrics) / metrics.density)
    }

    /** [text] in dp as far as this glyph follows it. One that has an end goes in whole steps, and under its own size only where the words beside it do. */
    internal fun held(text: Float) = if (most == Float.MAX_VALUE) text else Math.round(text).toFloat().coerceIn(least, most)

    /** The side of the box beside text of [text] pixels. */
    internal fun box(text: Float) = Math.round(text * BOX * scale.share)

    companion object {
        private const val BOX = 24f / 17f

        /** A sheet header's control: New Message, a chat's Back. */
        val Header = GlyphSize(TextStyle.Body.sp, GlyphScale.Large, isSemibold = true)
        /** Back on a pushed screen of a sheet, as large as the words beside it (`SheetBack` in Style.swift). */
        val SheetBack = GlyphSize(TextStyle.Body.sp, GlyphScale.Medium, isSemibold = true, most = HEADER_MOST, least = 0f)
        /** Messages in the phone's bar, at every size of text one size. The iPhone lets it grow in the system's upright bar alone (`applyTextSize` in ButtonBar.swift). */
        val Bar = GlyphSize(TextStyle.Body.sp, GlyphScale.Large, isSemibold = true, growsWithText = false)
        /** An option of the search field, of [size] in dp: the field works out what its disc allows at each size of text. */
        fun inDisc(size: Float) = GlyphSize(size, GlyphScale.Medium, isSemibold = false, growsWithText = false)
        /** A page button in a bar. The iPhone's is 19 pt in the large scale, which is a button's own, at every size of text: a long press shows it large. */
        val PageButton = GlyphSize(19f, GlyphScale.Large, isSemibold = false, growsWithText = false)
        /** A button in the tab gallery's bar: it grows with the text up to the iPhone's 21 (`applyGlyphSize` in GalleryChrome.swift). */
        val GalleryBar = GlyphSize(TextStyle.Body.sp, GlyphScale.Large, isSemibold = true, most = 21f)
        /** More in the same bar. */
        val GalleryMore = GlyphSize(TextStyle.Body.sp, GlyphScale.Large, isSemibold = false, most = 21f)
        /** Reload and Stop in the address pill: beside its text, and as that text no larger than the iPhone's largest usual size. */
        val PillControl = GlyphSize(TextStyle.Body.sp, GlyphScale.Medium, isSemibold = true, most = PILL_MOST)
        /** Page Appearance in the address pill. It ends where subheadline text does at the iPhone's largest usual size. */
        val PillPage = GlyphSize(TextStyle.Subheadline.sp, GlyphScale.Medium, isSemibold = false, most = 21f)
        /** A sign in the pill's text. */
        val PillSign = GlyphSize(TextStyle.Body.sp, GlyphScale.Small, isSemibold = false, most = PILL_MOST)
        /** The check of the row that is chosen. */
        val Chosen = GlyphSize(TextStyle.Body.sp, GlyphScale.Medium, isSemibold = true)
        /** A row's leading symbol. */
        val Row = GlyphSize(TextStyle.Body.sp, GlyphScale.Medium, isSemibold = false)
        /** Before a suggestion: it stops growing where its column still holds it, and the words go on. */
        val Suggestion = GlyphSize(TextStyle.Body.sp, GlyphScale.Medium, isSemibold = false, most = PILL_MOST)
        /** Over the word of a start page's shortcut: a button's own scale is the large one. It ends with that word, at the iPhone's largest usual size. */
        val StartShortcut = GlyphSize(TextStyle.Body.sp, GlyphScale.Large, isSemibold = false, most = PILL_MOST)
        /** A row's own Close, at every size of text. */
        val RowClose = GlyphSize(13f, GlyphScale.Medium, isSemibold = true, growsWithText = false)
        /** In the page sheet's address row, and in its chips and rows. */
        val SheetButton = GlyphSize(TextStyle.Body.sp, GlyphScale.Button, isSemibold = false)
        /** The same for a sign that is wider than its box on the iPhone: in ours it ends at the box. */
        val SheetButtonWide = GlyphSize(TextStyle.Body.sp * 1.11f, GlyphScale.Button, isSemibold = false)
        /** Before the title of a card over the page. */
        val CardSign = GlyphSize(TextStyle.Subheadline.sp, GlyphScale.Large, isSemibold = false)
        /** Over the word of a page sheet's tile. */
        val Tile = GlyphSize(TextStyle.Title2.sp, GlyphScale.Button, isSemibold = false)
        /** The same for a sign that is wider than its box on the iPhone: in ours it ends at the box. */
        val TileWide = GlyphSize(TextStyle.Title2.sp * 1.1f, GlyphScale.Button, isSemibold = false)
        /** A file's symbol in Downloads and the round button at the end of its row: both are one size. */
        val File = GlyphSize(TextStyle.Title2.sp, GlyphScale.Medium, isSemibold = false)
        /** A row's status mark: muted, waiting, not sent. */
        val Status = GlyphSize(TextStyle.Footnote.sp, GlyphScale.Small, isSemibold = false)
        /** A row's disclosure chevron. */
        val Disclosure = GlyphSize(TextStyle.Footnote.sp, GlyphScale.Medium, isSemibold = true)
        /** The mark before the words of a list's search field. */
        val FieldMark = GlyphSize(TextStyle.Body.sp, GlyphScale.Medium, isSemibold = false)
        /** The cross that empties such a field: a filled disc looks larger in our drawing. */
        val FieldCross = GlyphSize(TextStyle.Subheadline.sp, GlyphScale.Medium, isSemibold = false)
        /** Find on Page's Close, its two steps and its cross, as large as in the system's bar on the iPhone. The cross would grow into the count. */
        val FindCross = GlyphSize(TextStyle.Subheadline.sp, GlyphScale.Medium, isSemibold = false, growsWithText = false)
        val FindClose = GlyphSize(TextStyle.Body.sp, GlyphScale.Large, isSemibold = false, growsWithText = false)
        val FindStep = GlyphSize(15f, GlyphScale.Large, isSemibold = false, growsWithText = false)
        /** Over the words of a search that found nothing. */
        val NothingFound = GlyphSize(40f, GlyphScale.Medium, isSemibold = false)
        /** An empty screen's symbol over its sentence. */
        val Empty = GlyphSize(TextStyle.Title1.sp, GlyphScale.Medium, isSemibold = false)
        /** The same for a sign that is wider than its box on the iPhone: in ours it ends at the box. */
        val EmptyWide = GlyphSize(TextStyle.Title1.sp * 1.09f, GlyphScale.Medium, isSemibold = false)
        /** Behind a swiped row, at every size of text one size. */
        val Swiped = GlyphSize(TextStyle.Body.sp, GlyphScale.Medium, isSemibold = false, growsWithText = false)

        /** Inside a line of text. */
        fun inline(style: TextStyle) = GlyphSize(style.sp, GlyphScale.Small, isSemibold = style.weight >= TextStyle.Headline.weight)

        /** Centered on a round plate of [diameter] dp (Send, Play, a card's close mark). */
        fun plate(diameter: Float) = GlyphSize(Math.round(diameter * PLATE_SHARE).toFloat(), GlyphScale.Medium, isSemibold = true, growsWithText = false)

        /** A sheet's header ends here, in dp: the iPhone's body text at its first accessibility size. */
        const val HEADER_MOST = 28f

        /** The pill's text ends here, in dp: the iPhone's body text at its largest usual size. */
        const val PILL_MOST = 23f

        /** The glyph's size as a share of its plate. */
        const val PLATE_SHARE = 0.45f
    }
}
