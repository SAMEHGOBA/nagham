package com.instinct.nagham;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import exportkit.ExportPolicy;

/** Nagham's allow-list, in a class with no Android imports so the rule can be tested off-device. */
public final class NaghamExportPolicy {

    public static final String APP_ID = "com.instinct.nagham";

    public static final Set<String> ALLOWED = new HashSet<>(Arrays.asList(
            "app_theme", "art_spin", "art_motion",
            "notif_style", "notif_bg", "notif_size", "notif_accent",
            "keep_on_dismiss", "lock_player",
            "lyrics_color", "lyrics_highlight", "lyrics_wifi_only", "auto_lyrics",
            "lyrics_txt_export", "show_translation", "lyrics_source",
            "speed", "eq_preset", "bass_level", "fx_nightcore", "fx_8d",
            "playmode", "repeat", "sleep_end",
            "remember_position", "min_play_secs", "auto_close_idle",
            "shuffle_all", "random_shuffle", "replace_same_queue", "stop_on_swipe_away",
            "external_control", "prev_behavior", "back_behavior", "confirm_exit",
            "nextprev_ffrw", "ffrw_secs",
            "auto_scan", "album_merge", "folder_art", "hide_extra_tags", "show_filenames",
            "show_album_art", "sort_groups", "sort_group_albums", "np_zoom",
            "song_menu", "folder_menu",
            "pause_on_disconnect", "resume_on_connect", "exception_own_pause",
            "block_autoplay", "headset_double", "headset_triple"));

    public static final Set<String> BLOCKED = new HashSet<>(Arrays.asList(
            "folders", "excluded_dirs", "last_uris", "last_index", "last_pos", "last_cur",
            "p_url", "p_ver", "p_sha", "p_size", "last",
            "pl_art", "covers", "positions"));

    public static ExportPolicy get() {
        return new ExportPolicy(ALLOWED, BLOCKED);
    }

    private NaghamExportPolicy() {}
}
