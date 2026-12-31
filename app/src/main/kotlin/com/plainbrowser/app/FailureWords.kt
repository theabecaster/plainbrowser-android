package com.plainbrowser.app

import androidx.annotation.StringRes
import com.plainbrowser.core.browsercore.LoadFailure
import com.plainbrowser.platform.strings.R as Words

/** One plain sentence for each reason, and never the engine's own (the iPhone's `LoadFailure.message`). */
@get:StringRes
val LoadFailure.words: Int get() = when (this) {
    LoadFailure.Offline -> Words.string.s_youre_offline_d552c029
    LoadFailure.NotFound -> Words.string.s_plain_cant_find_this_site_497b9b91
    LoadFailure.Refused -> Words.string.s_the_site_refused_the_connection_c89fdb32
    LoadFailure.NotAnswering -> Words.string.s_the_site_isnt_answering_e84e3fa2
    LoadFailure.TimedOut -> Words.string.s_the_site_took_too_long_to_answer_9fec1ee5
    LoadFailure.NotPrivate -> Words.string.s_this_sites_connection_isnt_private_ef750e83
    LoadFailure.BadAddress -> Words.string.s_this_address_doesnt_work_443837e2
    LoadFailure.RedirectLoop -> Words.string.s_this_site_keeps_redirecting_27da08c9
    LoadFailure.BadResponse -> Words.string.s_the_site_sent_something_plain_cant_show_7c078686
    LoadFailure.BlockedPort -> Words.string.s_plain_doesnt_open_pages_on_this_port_5da495cc
    LoadFailure.Restricted -> Words.string.s_this_site_is_restricted_on_this_device_15255e45
    LoadFailure.LocalNetwork -> Words.string.s_page_localnetwork_4a4c29f2
    LoadFailure.BlockedByPlain -> Words.string.s_plains_ad_and_tracker_blocking_stopped_t_1d531863
    LoadFailure.Other -> Words.string.s_plain_couldnt_open_this_page_94441bd9
}
