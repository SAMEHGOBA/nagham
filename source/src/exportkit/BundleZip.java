package exportkit;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Writes the ZIP around the settings JSON, and reads it back.
 *
 * The kit produces a ZIP, not a bare .json, for one reason: a person who receives or re-imports a
 * file should be able to open it and see what it is. Inside:
 *
 *   README.txt       plain text, says what this file is and what is not in it
 *   settings.json    the allow-listed settings (SettingsBundle)
 *   <whatever the caller adds>   words, clips, layouts, ...
 *
 * Nothing here decides what is safe: it writes what the caller hands it. The caller is responsible
 * for filtering each entry it adds, with SecretFilter, before adding it.
 */
public final class BundleZip {

    /** Hard caps so a runaway data set cannot fill the phone. Adjust per app. */
    public static final long MAX_ENTRY_BYTES = 40L * 1024 * 1024;
    public static final long MAX_TOTAL_BYTES = 120L * 1024 * 1024;

    private BundleZip() { }

    /**
     * @param out          where to write the ZIP (the caller picks the location)
     * @param readme       the README text placed inside
     * @param settingsJson from SettingsBundle.write(...)
     * @param entries      extra files: name -> bytes, already filtered by the caller
     */
    public static File write(File out, String readme, String settingsJson, Map<String, byte[]> entries) throws Exception {
        long total = 0;
        File parent = out.getParentFile();
        if (parent != null) parent.mkdirs();
        ZipOutputStream z = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(out)));
        try {
            total += put(z, "README.txt", readme.getBytes("UTF-8"), total);
            total += put(z, "settings.json", settingsJson.getBytes("UTF-8"), total);
            if (entries != null) for (Map.Entry<String, byte[]> e : entries.entrySet())
                total += put(z, e.getKey(), e.getValue(), total);
        } finally {
            z.close();
        }
        return out;
    }

    private static long put(ZipOutputStream z, String name, byte[] data, long totalSoFar) throws Exception {
        if (data.length > MAX_ENTRY_BYTES) throw new IllegalArgumentException("entry too big: " + name);
        if (totalSoFar + data.length > MAX_TOTAL_BYTES) throw new IllegalArgumentException("bundle too big");
        z.putNextEntry(new ZipEntry(name));
        z.write(data);
        z.closeEntry();
        return data.length;
    }

    /** Reads every entry of a bundle, with the same caps. */
    public static Map<String, byte[]> read(File zip) throws Exception {
        Map<String, byte[]> out = new LinkedHashMap<>();
        java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(new FileInputStream(zip));
        long total = 0;
        try {
            ZipEntry e;
            byte[] buf = new byte[16384];
            while ((e = z.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                int n;
                while ((n = z.read(buf)) > 0) {
                    bo.write(buf, 0, n);
                    if (bo.size() > MAX_ENTRY_BYTES) throw new IllegalArgumentException("entry too big: " + e.getName());
                }
                total += bo.size();
                if (total > MAX_TOTAL_BYTES) throw new IllegalArgumentException("bundle too big");
                out.put(e.getName(), bo.toByteArray());
            }
        } finally {
            z.close();
        }
        return out;
    }

    /** A README that tells the person what they are holding. Keep it in their language. */
    public static String readme(String appName, String version, String apkSha) {
        StringBuilder sb = new StringBuilder();
        sb.append(appName).append(" — نسخة كاملة من الإعدادات\n");
        sb.append("الإصدار: ").append(version).append('\n');
        if (apkSha != null && !apkSha.isEmpty()) sb.append("بصمة ملف التطبيق: ").append(apkSha).append('\n');
        sb.append('\n');
        sb.append("الملف ده فيه الإعدادات اللي اخترت تصدّرها بس.\n");
        sb.append("مفيش فيه كلمات سر، ولا مفاتيح، ولا نصوص من الحافظة، ولا صور، ولا مسارات ملفات.\n");
        sb.append("مفيش فيه أي حاجة اتبعتت لأي مكان: الملف ده على جهازك، وإنت اللي بتبعته.\n");
        return sb.toString();
    }

    static byte[] readAll(InputStream in, long cap) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) {
            bo.write(buf, 0, n);
            if (bo.size() > cap) throw new IllegalArgumentException("too big");
        }
        return bo.toByteArray();
    }
}
