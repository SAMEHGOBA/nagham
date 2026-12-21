package com.instinct.nagham;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Writes edited song data into the real file (ID3 / Vorbis / iTunes tags) and then into the
 * system media database, so other apps see the change too.
 *
 * Nothing is written over the original until: the new bytes have been built and verified in
 * memory, written to a temp file in the cache and verified again from disk, and a backup copy
 * of the original has been saved in app storage and read back. If anything fails afterwards the
 * original is restored from that backup.
 */
public class TagWrite {

    public static final int OK = 0;          // file tags + media database
    public static final int DB_ONLY = 1;     // media database only
    public static final int UNSUPPORTED = 2; // we cannot tag this container
    public static final int REFUSED = 3;     // Android refused to let us write the file
    public static final int ERROR = 4;       // stopped before touching the file
    public static final int RESTORED = 5;    // something went wrong, original put back
    public static final int TRIM = 6;        // new file is shorter and could not be trimmed
    public static final int BROKEN = 7;      // write failed AND the restore failed

    private static final long MAX_FILE = 80L * 1024L * 1024L;

    public static class Result {
        public int code = ERROR;
        public String kind = TagCodec.KIND_NONE;
        public String msg = "";
        public String backupPath;
    }

    public static String kindName(String kind) {
        if (TagCodec.KIND_MP3.equals(kind)) return "MP3";
        if (TagCodec.KIND_FLAC.equals(kind)) return "FLAC";
        if (TagCodec.KIND_M4A.equals(kind)) return "M4A";
        return "";
    }

    private static String extOf(Song s) {
        String p = s.dataPath != null ? s.dataPath : s.contentUri;
        int i = p.lastIndexOf('.');
        if (i < 0 || i + 1 >= p.length()) return "";
        String e = p.substring(i + 1).toLowerCase(java.util.Locale.ROOT);
        if (e.length() > 5) return "";
        return e;
    }

    /** Cheap check used by the info dialog: read the first bytes and report the container. */
    public static String probeKind(Context c, Song s) {
        try {
            byte[] head = new byte[16];
            InputStream in = c.getContentResolver().openInputStream(Uri.parse(s.contentUri));
            if (in == null) return TagCodec.KIND_NONE;
            int n = in.read(head);
            in.close();
            byte[] b = new byte[Math.max(n, 0)];
            System.arraycopy(head, 0, b, 0, b.length);
            return TagCodec.kindOf(b, extOf(s));
        } catch (Throwable t) {
            return TagCodec.kindOf(null, extOf(s));
        }
    }

    /** Cover art straight from the picked image, scaled down so the file stays small. */
    public static byte[] coverBytes(Context c, Uri uri, int maxSide) {
        try {
            InputStream in = c.getContentResolver().openInputStream(uri);
            if (in == null) return null;
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeStream(in, null, o);
            in.close();
            int scale = 1;
            while (Math.max(o.outWidth, o.outHeight) / scale > maxSide * 2) scale *= 2;
            android.graphics.BitmapFactory.Options o2 = new android.graphics.BitmapFactory.Options();
            o2.inSampleSize = scale;
            in = c.getContentResolver().openInputStream(uri);
            android.graphics.Bitmap bm = android.graphics.BitmapFactory.decodeStream(in, null, o2);
            in.close();
            if (bm == null) return null;
            int w = bm.getWidth(), h = bm.getHeight();
            int big = Math.max(w, h);
            if (big > maxSide) {
                float f = maxSide / (float) big;
                bm = android.graphics.Bitmap.createScaledBitmap(bm, Math.max(1, (int) (w * f)),
                        Math.max(1, (int) (h * f)), true);
            }
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            bm.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, bo);
            return bo.toByteArray();
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Blocking call - run it off the UI thread.
     * Safe order: build -> verify in memory -> temp file -> verify from disk -> backup ->
     * overwrite -> verify on the device -> media database.
     */
    public static Result run(Context c, Song s, TagCodec.Tags tags) {
        Result r = new Result();
        Uri uri = Uri.parse(s.contentUri);
        String ext = extOf(s);

        // ---- 1. read the original ----
        byte[] src;
        try {
            src = readAll(c, uri);
        } catch (Throwable t) {
            r.msg = t.getMessage() != null ? t.getMessage() : "مش قادر أقرا الملف";
            return r;
        }
        if (src == null || src.length < 16) { r.msg = "الملف فاضي أو مش مقروء"; return r; }

        String kind = TagCodec.kindOf(src, ext);
        r.kind = kind;
        if (TagCodec.KIND_NONE.equals(kind)) {
            r.code = UNSUPPORTED;
            r.msg = "الصيغة دي مش من الصيغ اللي بنكتب فيها تاجات";
            return r;
        }

        // ---- 2. build the new bytes and check them in memory ----
        byte[] out;
        try {
            out = TagCodec.write(src, kind, tags);
        } catch (Throwable t) {
            r.msg = "الملف مش سليم أو الصيغة غريبة علينا";
            return r;
        }
        String bad = TagCodec.verify(kind, src, out, tags);
        if (bad != null) { r.msg = "التحقق قبل الكتابة فشل: " + bad; return r; }

        // ---- 3. write a temp copy in the cache and check it from disk ----
        File tmp = null;
        try {
            File dir = new File(c.getCacheDir(), "tagtmp");
            if (!dir.exists() && !dir.mkdirs()) { r.msg = "مش قادر أجهّز مساحة مؤقتة"; return r; }
            tmp = File.createTempFile("tag", ".tmp", dir);
            writeFile(tmp, out);
            byte[] back = readFile(tmp);
            if (back == null || back.length != out.length) {
                r.msg = "النسخة المؤقتة مش مطابقة";
                return r;
            }
            String bad2 = TagCodec.verify(kind, src, back, tags);
            if (bad2 != null) { r.msg = "النسخة المؤقتة مش سليمة: " + bad2; return r; }
        } catch (Throwable t) {
            r.msg = "مش قادر أكتب نسخة مؤقتة";
            return r;
        } finally {
            if (tmp != null) tmp.delete();
        }

        // ---- 4. keep a backup of the original until the overwrite is verified ----
        File backup = new File(new File(c.getFilesDir(), "tagbackup"), safeName(s.contentUri) + ".bak");
        try {
            File parent = backup.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            writeFile(backup, src);
            byte[] bb = readFile(backup);
            if (bb == null || bb.length != src.length
                    || !eq(TagCodec.payloadHash(src, kind), TagCodec.payloadHash(bb, kind))) {
                backup.delete();
                r.msg = "النسخة الاحتياطية مش مطابقة — مش هلمس الملف";
                return r;
            }
        } catch (Throwable t) {
            r.msg = "مش قادر أعمل نسخة احتياطية — مش هلمس الملف";
            return r;
        }

        // ---- 5. overwrite ----
        try {
            overwrite(c, uri, out);
        } catch (SecurityException se) {
            backup.delete();
            r.code = REFUSED;
            r.msg = "أندرويد رفض الكتابة في الملف";
            return r;
        } catch (Throwable t) {
            boolean ok = restore(c, uri, src);
            r.code = ok ? RESTORED : BROKEN;
            r.msg = ok ? "الكتابة وقفت في النص — رجّعنا الملف الأصلي" : "الكتابة وقفت والرجوع فشل";
            r.backupPath = backup.getAbsolutePath();
            return r;
        }

        // ---- 6. a shorter tag has to be trimmed, and a failed trim is not silent ----
        if (out.length < src.length) {
            if (!trimTo(c, uri, out.length)) {
                boolean ok = restore(c, uri, src);
                r.code = ok ? TRIM : BROKEN;
                r.msg = ok ? "الملف الجديد أقصر ومقدرناش نقصّه — رجّعنا الأصلي"
                        : "مقدرناش نقصّ الملف والرجوع فشل";
                r.backupPath = backup.getAbsolutePath();
                return r;
            }
        }

        // ---- 7. verify what actually landed on the device ----
        byte[] now;
        try {
            now = readAll(c, uri);
        } catch (Throwable t) {
            now = null;
        }
        String bad3 = now == null ? "مش قادر أقرا الملف بعد الكتابة"
                : TagCodec.verify(kind, src, now, tags);
        if (bad3 != null) {
            boolean ok = restore(c, uri, src);
            r.code = ok ? RESTORED : BROKEN;
            r.msg = ok ? "التحقق بعد الكتابة فشل (" + bad3 + ") — رجّعنا الأصلي"
                    : "التحقق بعد الكتابة فشل والرجوع فشل (" + bad3 + ")";
            r.backupPath = backup.getAbsolutePath();
            return r;
        }

        // ---- 8. media database, then drop the backup ----
        boolean db = updateMediaStore(c, uri, tags);
        backup.delete();
        r.code = OK;
        r.msg = db ? "اتكتبت في الملف وفي مكتبة الموبايل" : "اتكتبت في الملف نفسه";
        return r;
    }

    // ---------- file helpers ----------

    private static byte[] readAll(Context c, Uri uri) throws Exception {
        InputStream in = c.getContentResolver().openInputStream(uri);
        if (in == null) throw new Exception("مش قادر أفتح الملف");
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[64 * 1024];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > MAX_FILE) throw new Exception("الملف أكبر من 80 ميجا");
                bo.write(buf, 0, n);
            }
            return bo.toByteArray();
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
        }
    }

    private static void writeFile(File f, byte[] data) throws Exception {
        FileOutputStream fo = new FileOutputStream(f);
        try {
            fo.write(data);
            fo.flush();
            fo.getFD().sync();
        } finally {
            try { fo.close(); } catch (Throwable ignored) {}
        }
    }

    private static byte[] readFile(File f) {
        try {
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            try {
                byte[] b = new byte[(int) f.length()];
                int off = 0;
                while (off < b.length) {
                    int n = in.read(b, off, b.length - off);
                    if (n < 0) break;
                    off += n;
                }
                if (off != b.length) return null;
                return b;
            } finally {
                in.close();
            }
        } catch (Throwable t) {
            return null;
        }
    }

    private static void overwrite(Context c, Uri uri, byte[] data) throws Exception {
        ParcelFileDescriptor pfd = c.getContentResolver().openFileDescriptor(uri, "rw");
        if (pfd == null) throw new SecurityException("no fd");
        OutputStream os = new ParcelFileDescriptor.AutoCloseOutputStream(pfd);
        try {
            os.write(data);
            os.flush();
        } finally {
            try { os.close(); } catch (Throwable ignored) {}
        }
    }

    private static boolean trimTo(Context c, Uri uri, long len) {
        try {
            ParcelFileDescriptor p2 = c.getContentResolver().openFileDescriptor(uri, "rw");
            if (p2 == null) return false;
            try {
                android.system.Os.ftruncate(p2.getFileDescriptor(), len);
                return true;
            } finally {
                try { p2.close(); } catch (Throwable ignored) {}
            }
        } catch (Throwable t) {
            return false;
        }
    }

    /** Puts the original bytes back and checks them; returns false when that did not work. */
    private static boolean restore(Context c, Uri uri, byte[] src) {
        try {
            overwrite(c, uri, src);
            if (!trimTo(c, uri, src.length)) return false;
            byte[] now = readAll(c, uri);
            if (now == null || now.length != src.length) return false;
            return java.util.Arrays.equals(now, src);
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean eq(String a, String b) {
        return a != null && a.equals(b);
    }

    private static String safeName(String s) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-1");
            byte[] d = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < d.length; i++) sb.append(String.format("%02x", d[i]));
            return sb.toString();
        } catch (Throwable t) {
            return "backup" + Math.abs(s.hashCode());
        }
    }

    private static boolean updateMediaStore(Context c, Uri uri, TagCodec.Tags t) {
        try {
            ContentValues v = new ContentValues();
            if (t.title != null && !t.title.isEmpty()) v.put(MediaStore.Audio.Media.TITLE, t.title);
            if (t.artist != null && !t.artist.isEmpty()) v.put(MediaStore.Audio.Media.ARTIST, t.artist);
            if (t.album != null && !t.album.isEmpty()) v.put(MediaStore.Audio.Media.ALBUM, t.album);
            if (t.year != null && !t.year.isEmpty()) {
                try { v.put(MediaStore.Audio.Media.YEAR, Integer.parseInt(t.year)); } catch (Throwable ignored) {}
            }
            v.put(MediaStore.MediaColumns.DATE_MODIFIED, System.currentTimeMillis() / 1000);
            return c.getContentResolver().update(uri, v, null, null) > 0;
        } catch (Throwable t2) {
            return false;
        }
    }
}
