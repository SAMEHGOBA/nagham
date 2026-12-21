package com.instinct.nagham;

/** Which menu entries Nagham can actually carry out. The rest never appear. */
class SongMenuSupport {
    static boolean isSupported(String k) {
        return !"copy_folder".equals(k);
    }
}

class FolderMenuSupport {
    static boolean isSupported(String k) {
        return "play_all".equals(k) || "add_all_pl".equals(k) || "shortcut".equals(k)
                || "exclude".equals(k) || "shuffle_adv".equals(k) || "share".equals(k)
                || "speed".equals(k) || "stop_after".equals(k) || "rename".equals(k);
    }
}
