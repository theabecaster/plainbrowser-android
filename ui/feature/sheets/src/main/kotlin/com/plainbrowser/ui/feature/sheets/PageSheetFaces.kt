package com.plainbrowser.ui.feature.sheets

import androidx.annotation.StringRes
import com.plainbrowser.core.browsercore.PageSheetItem
import com.plainbrowser.platform.strings.R.string
import com.plainbrowser.ui.designsystem.Glyph

/**
 * How an item looks and is called (`pageSheetModel` and `Captions` in the iPhone's shell).
 *
 * @property name what it does, for a row, for TalkBack and for the large label
 * @property caption the short word under the glyph of a tile or a chip
 */
internal class PageSheetFace(val glyph: Glyph, @param:StringRes val name: Int, @param:StringRes val caption: Int = name)

/** @param isOn it holds, and a tap takes it back */
internal fun face(item: PageSheetItem, isOn: Boolean = false): PageSheetFace = when (item) {
    PageSheetItem.Back -> PageSheetFace(Glyph.Back, string.s_back_76900f1b)
    PageSheetItem.Forward -> PageSheetFace(Glyph.Disclosure, string.s_forward_f1c65e14)
    PageSheetItem.CopyLink -> PageSheetFace(Glyph.CopyLink, string.s_copy_link_724e78a3)
    PageSheetItem.Reload -> PageSheetFace(Glyph.Retry, string.s_reload_bdc090ec)
    PageSheetItem.Stop -> PageSheetFace(Glyph.StopLoading, string.s_stop_cae7d57b)

    PageSheetItem.Find -> PageSheetFace(Glyph.FindOnPage, string.s_find_on_page_a8df32a8, string.s_find_822b2ae4)
    PageSheetItem.Reader -> PageSheetFace(Glyph.Reader, if (isOn) string.s_hide_reader_ea53f24b else string.s_show_reader_c97fc545, string.s_reader_d8554253)
    PageSheetItem.Summarize -> PageSheetFace(Glyph.Summarize, string.s_summarize_page_1d1b42ac, string.s_summarize_e2683724)
    PageSheetItem.Translate ->
        if (isOn) PageSheetFace(Glyph.Translate, string.s_show_original_f5f8313a, string.s_translated_abbc13c1)
        else PageSheetFace(Glyph.Translate, string.s_translate_page_65b10cd6, string.s_translate_8fe14769)
    PageSheetItem.Share -> PageSheetFace(Glyph.Share, string.s_share_29887a5f)

    PageSheetItem.Favorite ->
        if (isOn) PageSheetFace(Glyph.Favorited, string.s_remove_from_favorites_33fb0dd3, string.s_favorite_ea713ecd)
        else PageSheetFace(Glyph.Favorite, string.s_add_to_favorites_2461cfb0, string.s_favorite_ea713ecd)
    PageSheetItem.ReadLater ->
        if (isOn) PageSheetFace(Glyph.ReadLater, string.s_remove_from_reading_list_e17f3f4e, string.s_saved_b5c120b3)
        else PageSheetFace(Glyph.ReadLater, string.s_read_later_14a22988)
    PageSheetItem.Package -> PageSheetFace(Glyph.Packages, if (isOn) string.s_show_package_50cf5bc1 else string.s_save_package_a3854281)
    PageSheetItem.Send -> PageSheetFace(Glyph.SendInPlain, string.s_send_in_plain_81f02018, string.s_send_f6f4688f)
    PageSheetItem.Comments -> PageSheetFace(Glyph.SiteComments, string.s_site_comments_7b111a04, string.s_comments_355f79f2)

    PageSheetItem.Listen, PageSheetItem.ListenControls -> PageSheetFace(Glyph.Listen, string.s_listen_to_page_a44b045e)
    PageSheetItem.SiteSettings -> PageSheetFace(Glyph.SiteSettings, string.s_site_settings_11fe1a57)
    PageSheetItem.HideControls -> PageSheetFace(Glyph.Frameless, string.s_hide_controls_cdfc659b)
    PageSheetItem.SavePDF -> PageSheetFace(Glyph.SavePdf, string.s_save_pdf_to_files_25e1c186)

    PageSheetItem.SwapPanes -> PageSheetFace(Glyph.SwapPanes, string.s_swap_panes_285f601c, string.s_swap_6ec282d4)
    PageSheetItem.ClosePane -> PageSheetFace(Glyph.ClosePane, string.s_close_pane_28d49f19)
    PageSheetItem.OtherPane -> PageSheetFace(Glyph.OtherPane, string.s_open_in_other_pane_3a4e922d, string.s_other_pane_10acccf9)
    PageSheetItem.SidePane -> PageSheetFace(Glyph.SidePane, if (isOn) string.s_hide_side_pane_093e08a3 else string.s_show_side_pane_e1427d0a, string.s_side_pane_16e5f03c)
    PageSheetItem.OtherWindows -> PageSheetFace(Glyph.OtherWindows, string.s_other_windows_52acedfd, string.s_windows_d598026a)

    PageSheetItem.LeavePrivate -> PageSheetFace(Glyph.LeavePrivate, string.s_leave_private_c4c0f447)
    PageSheetItem.Downloads -> PageSheetFace(Glyph.Downloads, string.s_downloads_d5fdc1af)
    PageSheetItem.NewTab -> PageSheetFace(Glyph.NewTab, string.s_new_tab_b2f8fd63)
    PageSheetItem.AllTabs -> PageSheetFace(Glyph.AllTabs, string.s_show_all_tabs_45ba8865, string.s_all_tabs_c1310ec5)
    PageSheetItem.History -> PageSheetFace(Glyph.Waiting, string.s_history_0e769600)
    PageSheetItem.ReadingList -> PageSheetFace(Glyph.ReadLater, string.s_menu_readinglist_802c898a)
    PageSheetItem.Packages -> PageSheetFace(Glyph.Packages, string.s_packages_40a20853)
    PageSheetItem.Favorites -> PageSheetFace(Glyph.Favorites, string.s_favorites_7a1f2a83)
    PageSheetItem.Settings -> PageSheetFace(Glyph.Settings, string.s_settings_74a883a0)
}

/** A tap on it opens a menu. */
internal val PageSheetItem.opensMenu get() = this == PageSheetItem.SiteSettings || this == PageSheetItem.OtherWindows || this == PageSheetItem.ListenControls
