package com.instinct.nagham;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.IBinder;
import android.provider.MediaStore;

import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.StreamingService;
import org.schabi.newpipe.extractor.localization.Localization;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.DeliveryMethod;
import org.schabi.newpipe.extractor.stream.StreamExtractor;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class DownloadService extends Service {
    public static final String A_DOWNLOAD = "com.instinct.nagham.DOWNLOAD";
    public static final String A_DONE = "com.instinct.nagham.DOWNLOAD_DONE";
    private static final String CH = "downloads";
    private static final int NOTIF_ID = 7;
    private static volatile boolean npInit = false;
    private NotificationManager nm;

    @Override public void onCreate() {
        super.onCreate();
        nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(CH, "التحميلات", NotificationManager.IMPORTANCE_LOW));
        }
    }

    @Override public int onStartCommand(Intent i, int flags, int startId) {
        if (i == null || !A_DOWNLOAD.equals(i.getAction())) { stopSelf(); return START_NOT_STICKY; }
        final String url = i.getStringExtra("url");
        final String quality = i.getStringExtra("quality");
        startForeground(NOTIF_ID, notif("بتجهيز التحميل...", -1, 0));
        new Thread(() -> {
            try {
                String result = doDownload(url, "medium".equals(quality));
                notifyResult(true, result);
            } catch (Exception e) {
                notifyResult(false, e.getMessage() == null ? "حصل خطأ أثناء التحميل" : e.getMessage());
            }
            stopForeground(true);
            stopSelf();
        }, "nagham-dl").start();
        return START_NOT_STICKY;
    }

    @Override public IBinder onBind(Intent i) { return null; }

    private Notification notif(String text, int max, int prog) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CH) : new Notification.Builder(this);
        b.setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("نغم — تحميل")
                .setContentText(text)
                .setOnlyAlertOnce(true)
                .setOngoing(true);
        if (max > 0) b.setProgress(max, prog, false); else b.setProgress(0, 0, true);
        return b.build();
    }

    private void progress(String text, int max, int prog) {
        nm.notify(NOTIF_ID, notif(text, max, prog));
    }

    private void notifyResult(boolean ok, String msg) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CH) : new Notification.Builder(this);
        b.setSmallIcon(ok ? android.R.drawable.stat_sys_download_done : android.R.drawable.stat_notify_error)
                .setContentTitle(ok ? "التحميل خلص ✅" : "التحميل ما نفعش ❌")
                .setContentText(msg)
                .setAutoCancel(true);
        nm.notify(NOTIF_ID + 1, b.build());
        Intent done = new Intent(A_DONE).setPackage(getPackageName());
        done.putExtra("ok", ok);
        done.putExtra("msg", msg);
        sendBroadcast(done);
    }

    private String doDownload(String url, boolean medium) throws Exception {
        String lower = url.toLowerCase(Locale.ROOT);
        String host = Uri.parse(url).getHost();
        if (host == null) throw new Exception("اللينك ده مش مفهوم");
        host = host.toLowerCase(Locale.ROOT);
        if (host.contains("spotify.com") || host.contains("anghami.com")) {
            throw new Exception("سبوتيفاي وأنغامي محميين بـ DRM ومش ممكن التحميل منهم للأسف. جرّب ساوند كلاود أو لينك أغنية مباشر.");
        }

        String path = Uri.parse(url).getPath();
        if (path == null) path = "";
        String p = path.toLowerCase(Locale.ROOT);
        if (p.endsWith(".mp3") || p.endsWith(".m4a") || p.endsWith(".aac") || p.endsWith(".ogg")
                || p.endsWith(".opus") || p.endsWith(".wav") || p.endsWith(".flac")) {
            String name = p.substring(p.lastIndexOf('/') + 1);
            if (name.isEmpty()) name = "song.mp3";
            saveStream(url, name, null);
            return "اتحفظت في مكتبة الأغاني: " + stripExt(name);
        }

        if (!npInit) {
            synchronized (DownloadService.class) {
                if (!npInit) {
                    NewPipe.init(new NPDownloader(), new Localization("ar", "EG"));
                    npInit = true;
                }
            }
        }
        StreamingService svc;
        try {
            svc = NewPipe.getServiceByUrl(url);
        } catch (Exception e) {
            throw new Exception("الموقع ده مش متدعم دلوقتي. ساوند كلاود شغال، ولينكات الأغاني المباشرة (mp3/m4a) كمان.");
        }
        progress("بنجيب معلومات الأغنية من " + svc.getServiceInfo().getName() + "...", -1, 0);
        StreamExtractor ex = svc.getStreamExtractor(url);
        ex.fetchPage();
        String title = ex.getName();
        if (title == null || title.trim().isEmpty()) title = "song";

        List<AudioStream> all = ex.getAudioStreams();
        List<AudioStream> streams = new ArrayList<>();
        if (all != null) {
            for (AudioStream a : all) {
                if (a.getDeliveryMethod() == DeliveryMethod.PROGRESSIVE_HTTP) streams.add(a);
            }
        }
        if (streams.isEmpty()) throw new Exception("مفيش نسخة صوت مباشرة متاحة للتحميل من اللينك ده.");
        streams.sort((x, y) -> Integer.compare(y.getAverageBitrate(), x.getAverageBitrate()));
        AudioStream pick = streams.get(0);
        if (medium && streams.size() > 1) pick = streams.get(streams.size() / 2);

        String ext = pick.getFormat() != null && pick.getFormat().suffix != null
                ? pick.getFormat().suffix : "m4a";
        String fileName = title.replaceAll("[\\\\/:*?\"<>|]", "_") + "." + ext;
        progress("بننزّل: " + title, -1, 0);
        saveStream(pick.getContent(), fileName, pick.getContent());
        return "اتحفظت في مكتبة الأغاني: " + title;
    }

    private String stripExt(String n) {
        int d = n.lastIndexOf('.');
        return d > 0 ? n.substring(0, d) : n;
    }

    private void saveStream(String srcUrl, String fileName, String unused) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(srcUrl).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; rv:128.0) Gecko/20100101 Firefox/128.0");
        c.setInstanceFollowRedirects(true);
        c.connect();
        int code = c.getResponseCode();
        if (code >= 400) throw new Exception("السيرفر رفض التحميل (كود " + code + ")");
        int total = c.getContentLength();
        InputStream in = c.getInputStream();

        OutputStream out;
        Uri itemUri = null;
        File legacyFile = null;
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Audio.Media.DISPLAY_NAME, fileName);
            v.put(MediaStore.Audio.Media.MIME_TYPE, mimeFor(fileName));
            v.put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/Nagham");
            v.put(MediaStore.Audio.Media.IS_PENDING, 1);
            itemUri = getContentResolver().insert(
                    MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
            if (itemUri == null) throw new Exception("مش قادر أحفظ في مكتبة الموسيقى");
            out = getContentResolver().openOutputStream(itemUri);
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_MUSIC), "Nagham");
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            legacyFile = new File(dir, fileName);
            out = new FileOutputStream(legacyFile);
        }

        long read = 0;
        byte[] buf = new byte[16384];
        int r;
        long lastNotif = 0;
        try {
            while ((r = in.read(buf)) != -1) {
                out.write(buf, 0, r);
                read += r;
                long now = System.currentTimeMillis();
                if (now - lastNotif > 500) {
                    lastNotif = now;
                    if (total > 0) {
                        progress("بننزّل... " + (read / 1024) + "KB", total, (int) read);
                    } else {
                        progress("بننزّل... " + (read / 1024) + "KB", -1, 0);
                    }
                }
            }
            out.flush();
        } finally {
            try { in.close(); } catch (Exception ignored) {}
            try { out.close(); } catch (Exception ignored) {}
            c.disconnect();
        }

        if (itemUri != null) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Audio.Media.IS_PENDING, 0);
            getContentResolver().update(itemUri, v, null, null);
        } else if (legacyFile != null) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Audio.Media.DATA, legacyFile.getAbsolutePath());
            v.put(MediaStore.Audio.Media.DISPLAY_NAME, fileName);
            v.put(MediaStore.Audio.Media.MIME_TYPE, mimeFor(fileName));
            getContentResolver().insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, v);
        }
    }

    private String mimeFor(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        if (n.endsWith(".mp3")) return "audio/mpeg";
        if (n.endsWith(".m4a") || n.endsWith(".aac")) return "audio/mp4";
        if (n.endsWith(".ogg") || n.endsWith(".opus")) return "audio/ogg";
        if (n.endsWith(".wav")) return "audio/wav";
        if (n.endsWith(".flac")) return "audio/flac";
        return "audio/*";
    }
}
