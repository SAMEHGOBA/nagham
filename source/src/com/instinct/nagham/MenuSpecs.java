package com.instinct.nagham;

/** Which entries the folder and song long-press menus offer (2.27, configurable in settings). */
class SongMenuSpec {
    static String[] keys() {
        return new String[]{"edit_tags", "playlist", "artist_art", "info", "share", "copy_name",
                "play_next", "queue_end", "repeat_one", "speed", "rename_file", "move_folder",
                "copy_folder", "delete", "ringtone", "shortcut", "exclude", "shuffle_adv",
                "preview", "stop_after"};
    }

    static String[] labels() {
        return new String[]{"تعديل الاسم والبيانات", "أضف لقائمة تشغيل / شيلها", "صورة الفنان من الإنترنت",
                "معلومات الأغنية", "شير الأغنية", "نسخ اسم الأغنية", "شغّلها بعد اللي شغالة",
                "ضيفها لآخر قائمة الانتظار", "كرر الأغنية دي", "سرعة التشغيل", "إعادة تسمية الملف",
                "نقل لمجلد تاني", "نسخ لمجلد تاني", "مسح الأغنية من الموبايل", "خليها نغمة رنين",
                "ضيف اختصار على الشاشة الرئيسية", "استبعدها من الفحص", "خلط متقدم",
                "معاينة (30 ثانية)", "وقّف بعد الأغنية دي"};
    }
}

class FolderMenuSpec {
    static String[] keys() {
        return new String[]{"play_all", "add_all_pl", "shortcut", "rename", "exclude", "shuffle_adv",
                "share", "edit_tags", "speed", "move", "copy", "delete", "stop_after"};
    }

    static String[] labels() {
        return new String[]{"شغّل المجلد كله", "أضف كل أغاني المجلد لقائمة", "اختصار على الشاشة الرئيسية",
                "إعادة تسمية المجلد", "استبعاد المجلد من الفحص", "خلط متقدم", "مشاركة المجلد",
                "تعديل وسوم كل أغاني المجلد", "سرعة التشغيل", "نقل المجلد", "نسخ المجلد",
                "حذف المجلد نهائيًا", "وقّف بعد آخر أغنية"};
    }
}
