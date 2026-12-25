package com.instinct.nagham;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.graphics.drawable.GradientDrawable;
import android.os.IBinder;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.ViewFlipper;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class MainActivity extends Activity {

    private static final int REQ_FOLDER_PICKER = 21;

    // home modes
    private static final int M_ALL = 0, M_FOLDERS = 1, M_RECENT = 2, M_FAV = 3,
            M_MOST = 4, M_LEAST = 5, M_PLAYLISTS = 6, M_QUEUE = 7,
            M_FOLDER_SONGS = 8, M_PLAYLIST_SONGS = 9, M_ARTIST = 10,
            M_RECENTLY_PLAYED = 11, M_ARTISTS = 12, M_ALBUMS = 13, M_ALBUM_SONGS = 14,
            M_GROUP_ALBUMS = 15, M_GROUP_ALBUM_SONGS = 16;

    /** 0 = artist, 1 = album artist, 2 = composer: which tag the group screens browse by */
    private int groupField = 0;
    private String groupValue;
    private static final String ALL_ROW = "\u0001all";
    private final java.util.HashMap<String, Integer> grpSongs = new java.util.HashMap<>();
    private final java.util.HashMap<String, Integer> grpAlbums = new java.util.HashMap<>();
    private final java.util.HashMap<String, Long> grpDur = new java.util.HashMap<>();
    private final java.util.HashMap<String, Song> grpFirst = new java.util.HashMap<>();

    private List<Song> allSongs = new ArrayList<>();
    private List<Song> songs = new ArrayList<>();      // after folder filter
    private List<Song> filtered = new ArrayList<>();   // rows for song modes
    private List<String> folderRows = new ArrayList<>();
    private List<String> playlistRows = new ArrayList<>();
    private List<String> browseRows = new ArrayList<>();   // artists / albums lists
    private String openAlbum;
    private int mode = M_ALL;
    private String openFolder;
    private String openPlaylist;
    private String artistFilter;

    private RowAdapter adapter;
    private PlayerService svc;
    private boolean bound = false;
    private boolean restored = false;
    private final Handler h = new Handler();
    private boolean seeking = false;
    private int lastIndex = -1;

    private android.graphics.Bitmap defaultArtBmp;
    private int visualizerSession = -1;

    private LyricsStore.Lyrics lyrics;
    private List<String> translations;
    private int lyricsActiveIdx = -2;
    private final List<TextView> lyricViews = new ArrayList<>();
    private final List<TextView> lyricTransViews = new ArrayList<>();

    private SharedPreferences prefs() { return getSharedPreferences("settings", MODE_PRIVATE); }

    private final ServiceConnection conn = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder b) {
            svc = ((PlayerService.LocalBinder) b).svc();
            bound = true;
            refreshPlayerUi();
            if (!landedOnPlayer && svc != null && svc.current() != null) showPlayerPage();
            tryRestoreLast();
            if (pendingViewUri != null) {
                android.net.Uri u = pendingViewUri;
                pendingViewUri = null;
                playExternal(u);
            }
        }
        @Override public void onServiceDisconnected(ComponentName name) { bound = false; svc = null; }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        wireBrowseChips();
        attachPlayerSwipe();
        npZoom = prefs().getFloat("np_zoom", 0f);
        applyNpZoom();
        wireVolume();
        wireZoomButton();
        wireUpdater();
        if (getIntent() != null && getIntent().getStringExtra("play_uri") != null)
            pendingPlayUri = getIntent().getStringExtra("play_uri");
        applyAppTheme();

        adapter = new RowAdapter();
        android.widget.ListView lv = findViewById(R.id.song_list);
        lv.setAdapter(adapter);
        lv.setOnItemClickListener((p, v, pos, id) -> onRowClick(pos));
        lv.setOnItemLongClickListener((p, v, pos, id) -> onRowLongClick(pos));

        EditText search = findViewById(R.id.search);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) { refreshRows(); }
            public void afterTextChanged(Editable s) {}
        });

        setupChips();
        setupMenu();
        setupDrawer();
        attachEdgeSwipe();
        findViewById(R.id.btn_add_all_pl).setOnClickListener(v -> addGroupToPlaylist());

        findViewById(R.id.btn_play).setOnClickListener(v -> send(PlayerService.A_TOGGLE));
        attachHoldSeek(findViewById(R.id.btn_next), true);
        attachHoldSeek(findViewById(R.id.btn_prev), false);
        findViewById(R.id.mini_play).setOnClickListener(v -> send(PlayerService.A_TOGGLE));
        findViewById(R.id.mini_close).setOnClickListener(v -> send(PlayerService.A_QUIT));
        setupSkipButtons();
        setupPlayerLinks();
        findViewById(R.id.mini_player).setOnClickListener(v -> ((ViewFlipper) findViewById(R.id.flipper)).setDisplayedChild(1));
        findViewById(R.id.btn_back_player).setOnClickListener(v -> ((ViewFlipper) findViewById(R.id.flipper)).setDisplayedChild(1));

        WaveProgress wave = findViewById(R.id.wave);
        wave.setListener(new WaveProgress.Listener() {
            public void onSeek(float f) {
                if (bound && svc != null && svc.duration() > 0) svc.seekTo((int) (f * svc.duration()));
            }
            public void onScrub(boolean scrubbing) { seeking = scrubbing; }
        });

        findViewById(R.id.lyrics_inline).setOnClickListener(v -> {
            ((ViewFlipper) findViewById(R.id.flipper)).setDisplayedChild(2);
            loadLyricsForCurrent();
        });

        setupPlayerTools();
        setupLyricsPage();
        applyArtStyle();
        checkPermsAndLoad();
        handleViewIntent(getIntent());
        registerDownloadReceiver();
        try {
            IntentFilter cf = new IntentFilter(PlayerService.ACTION_CLOSED);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(closedReceiver, cf, Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(closedReceiver, cf);
        } catch (Throwable ignored) {}
        startTicker();
    }

    // the service says the player was closed (X / swipe / notification) -> close the screen too
    private final BroadcastReceiver closedReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (i != null && PlayerService.ACTION_CLOSED.equals(i.getAction())) {
                try { finishAndRemoveTask(); } catch (Throwable t) { finish(); }
            }
        }
    };

    // ---------- back ----------
    @Override
    public void onBackPressed() {
        if (settingsOpen()) { closeSettings(); return; }
        View menu = findViewById(R.id.menu_panel);
        if (menu.getVisibility() == View.VISIBLE) { toggleMenu(); return; }
        ViewFlipper f = findViewById(R.id.flipper);
        int cur = f.getDisplayedChild();
        if (cur == 2) f.setDisplayedChild(1);
        else if (cur == 1) f.setDisplayedChild(0);
        else if (mode == M_FOLDER_SONGS) { mode = M_FOLDERS; refreshRows(); }
        else if (mode == M_PLAYLIST_SONGS) { mode = M_PLAYLISTS; refreshRows(); }
        else if (mode == M_ALBUM_SONGS) { mode = M_ALBUMS; refreshRows(); }
        else if (mode == M_ARTIST) { mode = M_ARTISTS; refreshRows(); }
        else if (mode != M_ALL) { mode = M_ALL; refreshRows(); }
        else {
            String bb = prefs().getString("back_behavior", "back");
            if ("exit".equals(bb) || prefs().getBoolean("confirm_exit", false)) {
                new AlertDialog.Builder(this)
                        .setTitle("تخرج من نغم؟")
                        .setMessage("الموسيقى هتفضل شغالة في الخلفية.")
                        .setPositiveButton("خروج", (d, w) -> finish())
                        .setNegativeButton("كمّل", null)
                        .show();
            } else if ("minimize".equals(bb)) {
                moveTaskToBack(true);
            } else {
                moveTaskToBack(true);
            }
        }
    }

    // ---------- add a whole folder / artist / album to a playlist ----------
    private String currentGroupName() {
        if (mode == M_FOLDER_SONGS) return openFolder == null ? null : new File(openFolder).getName();
        if (mode == M_ARTIST) return artistFilter;
        if (mode == M_ALBUM_SONGS) return openAlbum;
        return null;
    }

    // every song of the open group, ignoring the search box
    private List<Song> currentGroupSongs() {
        List<Song> out = new ArrayList<>();
        if (mode == M_FOLDER_SONGS) {
            if (openFolder == null) return out;
            for (Song s : songs) if (s.dataPath != null && s.dataPath.startsWith(openFolder + "/")) out.add(s);
        } else if (mode == M_ARTIST) {
            for (Song s : songs) if (s.displayArtist().equals(artistFilter)) out.add(s);
        } else if (mode == M_ALBUM_SONGS) {
            for (Song s : songs) if (albumOf(s).equals(openAlbum)) out.add(s);
        }
        return out;
    }

    private void addGroupToPlaylist() {
        String name = currentGroupName();
        if (name == null) return;
        List<Song> list = currentGroupSongs();
        if (list.isEmpty()) {
            Toast.makeText(this, "مفيش أغاني هنا", Toast.LENGTH_SHORT).show();
            return;
        }
        buildAddManyToPlaylistDialog(list, name);
    }

    private int addAllToPlaylist(List<Song> list, String playlist) {
        List<String> have = new ArrayList<>(LibraryStore.getPlaylist(this, playlist));
        int added = 0;
        for (Song s : list) {
            if (!have.contains(s.contentUri)) { have.add(s.contentUri); added++; }
        }
        if (added > 0) LibraryStore.replacePlaylist(this, playlist, have);
        return added;
    }

    // one action for a whole group: pick an existing playlist or make one named after the group
    private void buildAddManyToPlaylistDialog(final List<Song> list, final String suggested) {
        final List<String> names = LibraryStore.getPlaylistNames(this);
        final AlertDialog[] dlg = new AlertDialog[1];

        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12), dp(6), dp(12), dp(6));
        sv.addView(box);

        TextView head = new TextView(this);
        head.setText(list.size() + " أغنية من «" + suggested + "»");
        head.setTextSize(13);
        head.setTextColor(0xFF8A8AA0);
        head.setPadding(dp(10), dp(4), dp(10), dp(8));
        box.addView(head);

        TextView newRow = new TextView(this);
        newRow.setText("＋ قائمة جديدة...");
        newRow.setTextSize(15);
        newRow.setTextColor(0xFF9C7CFF);
        newRow.setPadding(dp(10), dp(14), dp(10), dp(14));
        newRow.setOnClickListener(v -> {
            if (dlg[0] != null) dlg[0].dismiss();
            EditText et = new EditText(this);
            et.setText(suggested);
            et.setHint("اسم القائمة");
            new AlertDialog.Builder(this).setTitle("قائمة جديدة").setView(et)
                    .setPositiveButton("إنشاء وإضافة الكل", (dd, ww) -> {
                        String n = et.getText().toString().trim();
                        if (n.isEmpty()) return;
                        LibraryStore.createPlaylist(this, n);
                        int added = addAllToPlaylist(list, n);
                        Toast.makeText(this, "اتضافت " + added + " أغنية لـ«" + n + "»", Toast.LENGTH_LONG).show();
                    })
                    .setNegativeButton("إلغاء", null).show();
        });
        box.addView(newRow);

        if (names.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("مفيش قوائم لسه — اعمل واحدة من فوق");
            empty.setTextSize(13);
            empty.setTextColor(0xFF8A8AA0);
            empty.setPadding(dp(10), dp(6), dp(10), dp(12));
            box.addView(empty);
        }

        for (final String name : names) {
            List<String> have = LibraryStore.getPlaylist(this, name);
            int inside = 0;
            for (Song s : list) if (have.contains(s.contentUri)) inside++;

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), 0, dp(10), 0);
            row.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            TextView label = new TextView(this);
            label.setText(name);
            label.setTextSize(15);
            label.setSingleLine(true);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            label.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            label.setPadding(0, dp(13), 0, dp(13));
            row.addView(label);

            TextView count = new TextView(this);
            count.setText(inside + "/" + list.size());
            count.setTextSize(12);
            count.setTextColor(inside == list.size() ? 0xFF4CAF50 : 0xFF8A8AA0);
            count.setPadding(dp(4), 0, dp(4), 0);
            row.addView(count);

            row.setOnClickListener(v -> {
                int added = addAllToPlaylist(list, name);
                if (added == 0) Toast.makeText(this, "كلهم موجودين في «" + name + "» خلاص", Toast.LENGTH_SHORT).show();
                else Toast.makeText(this, "اتضافت " + added + " أغنية لـ«" + name + "»", Toast.LENGTH_LONG).show();
                if (dlg[0] != null) dlg[0].dismiss();
            });

            box.addView(row);
        }

        dlg[0] = new AlertDialog.Builder(this)
                .setTitle("أضف «" + suggested + "» لقائمة")
                .setView(sv)
                .setNegativeButton("تم", null)
                .show();
    }

    // ---------- backup to / from a file the user picks (Drive, device, anywhere) ----------
    private static final int REQ_BACKUP_SAVE = 31, REQ_BACKUP_OPEN = 32;
    private static final String BACKUP_APP = "com.instinct.nagham";
    private static final String[] BACKUP_FILES = {"settings", "library"};

    private void startBackupSave() {
        String stamp = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(new java.util.Date());
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json")
                .putExtra(Intent.EXTRA_TITLE, "nagham-backup-" + stamp + ".json");
        try {
            startActivityForResult(i, REQ_BACKUP_SAVE);
        } catch (Throwable t) {
            Toast.makeText(this, "مفيش تطبيق على الجهاز بيحفظ ملفات", Toast.LENGTH_LONG).show();
        }
    }

    private void startBackupOpen() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES,
                        new String[]{"application/json", "text/plain", "application/octet-stream"});
        try {
            startActivityForResult(i, REQ_BACKUP_OPEN);
        } catch (Throwable t) {
            Toast.makeText(this, "مفيش تطبيق على الجهاز بيفتح ملفات", Toast.LENGTH_LONG).show();
        }
    }

    private void writeBackupTo(final android.net.Uri uri) {
        Toast.makeText(this, "بيحفظ النسخة...", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String err = null;
            try {
                String json = PrefsBackup.exportJson(this, BACKUP_APP, BACKUP_FILES);
                java.io.OutputStream os = getContentResolver().openOutputStream(uri, "wt");
                if (os == null) throw new java.io.IOException("مفيش صلاحية كتابة على المكان ده");
                try {
                    os.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    os.flush();
                } finally { os.close(); }
            } catch (Throwable t) {
                err = String.valueOf(t.getMessage());
            }
            final String e = err;
            runOnUiThread(() -> Toast.makeText(this, e == null
                    ? "اتحفظت النسخة الاحتياطية (إعدادات + مكتبة + سجل استماع)."
                    : "مقدرتش أحفظ النسخة: " + e, Toast.LENGTH_LONG).show());
        }).start();
    }

    private void readBackupFrom(final android.net.Uri uri) {
        Toast.makeText(this, "بيقرأ الملف...", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String json = null, err = null;
            try {
                java.io.InputStream is = getContentResolver().openInputStream(uri);
                if (is == null) throw new java.io.IOException("مفيش صلاحية قراءة للملف");
                try {
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
                    json = bo.toString("UTF-8");
                } finally { is.close(); }
            } catch (Throwable t) {
                err = String.valueOf(t.getMessage());
            }
            final String j = json, e = err;
            runOnUiThread(() -> {
                if (j == null) {
                    Toast.makeText(this, "مقدرتش أقرأ الملف: " + e, Toast.LENGTH_LONG).show();
                    return;
                }
                String problem = PrefsBackup.check(j, BACKUP_APP);
                if (problem != null) {
                    Toast.makeText(this, problem, Toast.LENGTH_LONG).show();
                    return;
                }
                confirmImport(j);
            });
        }).start();
    }

    private void confirmImport(final String json) {
        new AlertDialog.Builder(this)
                .setTitle("استيراد نسخة احتياطية")
                .setMessage("النسخة اتعملت: " + PrefsBackup.createdText(json)
                        + "\n\nهيتم استبدال إعدادات التطبيق وقوائم التشغيل والمفضلة وسجل الاستماع باللي في النسخة. مفيش رجوع بعد كده.")
                .setPositiveButton("استيراد", (d, w) -> {
                    try {
                        PrefsBackup.importJson(this, json, BACKUP_APP, BACKUP_FILES);
                        int pls = LibraryStore.getPlaylistNames(this).size();
                        int favs = LibraryStore.getFavorites(this).size();
                        Toast.makeText(this, "اترجعت النسخة: " + pls + " قائمة، " + favs + " مفضلة. التطبيق هيعيد تشغيل نفسه.",
                                Toast.LENGTH_LONG).show();
                        new Handler().postDelayed(this::recreate, 1300);
                    } catch (Throwable t) {
                        Toast.makeText(this, "الاستيراد فشل: " + t.getMessage(), Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    // ---------- navigation drawer ----------
    private String albumMerge = "name_aa";

    private String albumOf(Song s) {
        String base = (s.album == null || s.album.trim().isEmpty() || s.album.equals("<unknown>"))
                ? "ألبوم غير معروف" : s.album.trim();
        String strat = albumMerge;
        if ("name".equals(strat)) return base;
        String aa = blank(s.albumArtist) ? s.displayArtist() : s.albumArtist.trim();
        if ("name_aa_comp_year".equals(strat)) {
            StringBuilder sb = new StringBuilder(base).append(" • ").append(aa);
            if (!blank(s.composer)) sb.append(" • ").append(s.composer.trim());
            if (s.year > 0) sb.append(" • ").append(s.year);
            return sb.toString();
        }
        return base + " • " + aa;
    }

    private static boolean blank(String v) {
        return v == null || v.trim().isEmpty() || v.equals("<unknown>");
    }

    /** the tag the group screens are currently browsing: artist, album artist or composer */
    private String fieldOf(Song s) {
        if (groupField == 1) return blank(s.albumArtist) ? s.displayArtist() : s.albumArtist.trim();
        if (groupField == 2) return blank(s.composer) ? "ملحن غير معروف" : s.composer.trim();
        return s.displayArtist();
    }

    private String groupNoun() {
        return groupField == 1 ? "فنانين الألبومات" : groupField == 2 ? "الملحنين" : "الفنانين";
    }

    private String groupNounOne() {
        return groupField == 1 ? "فنان الألبوم" : groupField == 2 ? "الملحن" : "الفنان";
    }

    private List<Song> songsOfGroup(String v) {
        List<Song> out = new ArrayList<>();
        if (v == null) return out;
        for (Song s : songs) if (fieldOf(s).equals(v)) out.add(s);
        return out;
    }

    private int yearOf(List<Song> l) {
        for (Song s : l) if (s.year > 0) return s.year;
        return 0;
    }

    private void setupDrawer() {
        int[] ids = {R.id.drawer_recent_added, R.id.drawer_most, R.id.drawer_recently_played,
                R.id.drawer_fav, R.id.drawer_artists, R.id.drawer_albums,
                R.id.drawer_playlists, R.id.drawer_all};
        int[] modes = {M_RECENT, M_MOST, M_RECENTLY_PLAYED, M_FAV, M_ARTISTS, M_ALBUMS,
                M_PLAYLISTS, M_ALL};
        for (int i = 0; i < ids.length; i++) {
            final int m = modes[i];
            findViewById(ids[i]).setOnClickListener(v -> {
                toggleMenu();
                ViewFlipper f = findViewById(R.id.flipper);
                if (f.getDisplayedChild() != 0) f.setDisplayedChild(0);
                setMode(m);
            });
        }
    }

    // swipe in from the right edge (RTL start) to open the drawer
    private void attachEdgeSwipe() {
        View.OnTouchListener l = new View.OnTouchListener() {
            float x0, y0;
            boolean armed;
            @Override public boolean onTouch(View v, android.view.MotionEvent e) {
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        armed = e.getX() > v.getWidth() - dp(30);
                        x0 = e.getX(); y0 = e.getY();
                        return false;
                    case android.view.MotionEvent.ACTION_MOVE:
                        if (armed && (e.getX() - x0) < -dp(36) && Math.abs(e.getY() - y0) < dp(60)) {
                            armed = false;
                            View panel = findViewById(R.id.menu_panel);
                            if (panel != null && panel.getVisibility() != View.VISIBLE) toggleMenu();
                            return true;
                        }
                        return false;
                    default:
                        armed = false;
                        return false;
                }
            }
        };
        View list = findViewById(R.id.song_list);
        if (list != null) list.setOnTouchListener(l);
        View page = findViewById(R.id.page_list);
        if (page != null) page.setOnTouchListener(l);
    }

    // ---------- chips ----------
    private void setupChips() {
        findViewById(R.id.chip_all).setOnClickListener(v -> setMode(M_ALL));
        findViewById(R.id.chip_folders).setOnClickListener(v -> setMode(M_FOLDERS));
        findViewById(R.id.chip_recent).setOnClickListener(v -> setMode(M_RECENT));
        findViewById(R.id.chip_fav).setOnClickListener(v -> setMode(M_FAV));
        findViewById(R.id.chip_most).setOnClickListener(v -> setMode(M_MOST));
        findViewById(R.id.chip_least).setOnClickListener(v -> setMode(M_LEAST));
        findViewById(R.id.chip_playlists).setOnClickListener(v -> setMode(M_PLAYLISTS));
        findViewById(R.id.chip_queue).setOnClickListener(v -> setMode(M_QUEUE));
    }

    private void setMode(int m) {
        mode = m;
        refreshRows();
    }

    private boolean isGroupMode() {
        return mode == M_ARTISTS || mode == M_GROUP_ALBUMS || mode == M_GROUP_ALBUM_SONGS;
    }

    /** the two extra browse chips: album artist and composer */
    private AudioManager amgr;
    private BroadcastReceiver volReceiver;

    private int volPercent() {
        if (amgr == null) return 0;
        int max = Math.max(1, amgr.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        return Math.round(100f * amgr.getStreamVolume(AudioManager.STREAM_MUSIC) / max);
    }

    private void updateVolLabel() {
        String p = volPercent() + "٪";
        TextView pct = findViewById(R.id.vol_pct);
        if (pct != null) pct.setText(p);
        Button btn = findViewById(R.id.btn_volume);
        if (btn != null) btn.setText(p);
    }

    /** the fader: press it to see the level, drag it to change it */
    private void wireVolume() {
        amgr = (AudioManager) getSystemService(AUDIO_SERVICE);
        final SeekBar bar = findViewById(R.id.vol_bar);
        final View row = findViewById(R.id.vol_row);
        final Button btn = findViewById(R.id.btn_volume);
        if (amgr == null || bar == null || row == null || btn == null) return;
        bar.setMax(amgr.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        bar.setProgress(amgr.getStreamVolume(AudioManager.STREAM_MUSIC));
        updateVolLabel();
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                if (fromUser && amgr != null) {
                    try { amgr.setStreamVolume(AudioManager.STREAM_MUSIC, p, 0); } catch (Throwable ignored) {}
                }
                updateVolLabel();
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        btn.setOnClickListener(v -> {
            boolean show = row.getVisibility() != View.VISIBLE;
            row.setVisibility(show ? View.VISIBLE : View.GONE);
            // the fader shows the level itself: hide the pill while it is open so the same
            // number is not on screen twice (INVISIBLE keeps the toolbar spacing steady)
            btn.setVisibility(show ? View.INVISIBLE : View.VISIBLE);
            if (show) {
                bar.setProgress(amgr.getStreamVolume(AudioManager.STREAM_MUSIC));
                updateVolLabel();
                Toast.makeText(this, "مستوى الصوت " + volPercent() + "٪", Toast.LENGTH_SHORT).show();
            }
        });
        volReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                if (amgr == null) return;
                bar.setProgress(amgr.getStreamVolume(AudioManager.STREAM_MUSIC));
                updateVolLabel();
            }
        };
        try {
            registerReceiver(volReceiver, new IntentFilter("android.media.VOLUME_CHANGED_ACTION"));
        } catch (Throwable ignored) {}
    }

    private static final String[] UPD_KEYS = {"state", "version", "size"};

    /** the quiet update card: floats over whichever page is open, only when a newer release exists */
    private void wireUpdater() {
        Updater.listener = (state, version, size) -> showUpdateState(state, version, size);
        FrameLayout root = null;
        try {
            ViewGroup content = (ViewGroup) findViewById(android.R.id.content);
            root = (FrameLayout) content.getChildAt(0);
        } catch (Throwable ignored) {}
        if (root != null && root.findViewById(R.id.update_card) == null) {
            View card = getLayoutInflater().inflate(R.layout.view_update_card, root, false);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
            lp.gravity = Gravity.BOTTOM;
            lp.setMargins(dp(12), 0, dp(12), dp(76));
            root.addView(card, lp);
        }
        View now = findViewById(R.id.update_now);
        View later = findViewById(R.id.update_later);
        if (now != null) now.setOnClickListener(v -> Updater.install(this));
        if (later != null) later.setOnClickListener(v -> {
            View card = findViewById(R.id.update_card);
            if (card != null) card.setVisibility(View.GONE);
        });
        Updater.restorePending(this);
        Updater.check(this, false);
    }

    private boolean manualUpdateCheck = false;

    /** the About entry: ask GitHub right now instead of waiting for the daily check */
    private void manualUpdateCheck() {
        manualUpdateCheck = true;
        Toast.makeText(this, "بندوّر على تحديث...", Toast.LENGTH_SHORT).show();
        Updater.check(this, true);
    }

    private void showUpdateState(String state, String version, long size) {
        View card = findViewById(R.id.update_card);
        TextView title = findViewById(R.id.update_title);
        TextView sub = findViewById(R.id.update_sub);
        Button now = findViewById(R.id.update_now);
        if (card == null || title == null || sub == null || now == null) return;
        if ("current".equals(state)) {
            card.setVisibility(View.GONE);
            if (manualUpdateCheck) {
                manualUpdateCheck = false;
                String vn = "";
                try { vn = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Throwable ignored) {}
                Toast.makeText(this, "عندك آخر إصدار — نغم " + vn, Toast.LENGTH_LONG).show();
            }
            return;
        }
        if ("new".equals(state)) {
            title.setText("تحديث جديد متاح — نغم " + version);
            String mb = size > 0 ? String.format(java.util.Locale.US, "%.1f", size / 1048576.0) : "";
            sub.setText("إصدار أحدث من اللي عندك" + (mb.isEmpty() ? "" : " (" + mb + " ميجا)") + ". نزّله وثبّته من هنا.");
            now.setText("نزّل وثبّت");
            now.setEnabled(true);
            card.setVisibility(View.VISIBLE);
            return;
        }
        if ("downloading".equals(state)) {
            sub.setText("بينزّل التحديث... استنى شوية.");
            now.setText("بينزّل");
            now.setEnabled(false);
            card.setVisibility(View.VISIBLE);
            return;
        }
        if ("ready".equals(state) || "resume".equals(state)) {
            sub.setText("نزّل تمام. بيفتح مثبّت أندرويد دلوقتي.");
            now.setText("تثبيت");
            now.setEnabled(true);
            card.setVisibility(View.VISIBLE);
            return;
        }
        if ("perm".equals(state)) {
            sub.setText("اسمح لنغم بتثبيت التطبيقات من الإعدادات اللي فتحت، وأول ما ترجع هيكمّل لوحده.");
            now.setText("فتح الإعدادات");
            now.setEnabled(true);
            card.setVisibility(View.VISIBLE);
            return;
        }
        if ("busy".equals(state)) {
            sub.setText("فيه تنزيل شغّال بالفعل.");
            return;
        }
        String why;
        if ("badhash".equals(state)) why = "الملف اللي نزل مش مطابق للبصمة، مسحناه. جرّب تاني.";
        else if ("badsig".equals(state)) why = "توقيع الملف مختلف عن توقيع نغم، مش هنثبّته.";
        else if ("badpkg".equals(state)) why = "الملف ده مش نسخة نغم صالحة.";
        else if ("oldver".equals(state)) why = "الملف اللي نزل أقدم من النسخة اللي عندك.";
        else if ("permfail".equals(state)) why = "مش قادرين نفتح إعدادات التثبيت. افتحها بإيدك من إعدادات الجهاز.";
        else why = "التحديث مشي مش تمام. جرّب تاني بعد شوية.";
        if (manualUpdateCheck) {
            manualUpdateCheck = false;
            Toast.makeText(this, why, Toast.LENGTH_LONG).show();
            card.setVisibility(View.GONE);
            return;
        }
        title.setText("التحديث مشي مش تمام");
        sub.setText(why);
        now.setText("جرّب تاني");
        now.setEnabled(true);
        card.setVisibility(View.VISIBLE);
    }

    @Override protected void onResume() {
        super.onResume();
        Updater.onResume(this);
        Updater.check(this, false);
    }

    private static final int REQ_FULL_EXPORT = 34;

    /** the warning first, then the system file picker: never a fixed path */
    private void confirmFullExport() {
        new AlertDialog.Builder(this)
                .setTitle("إيه اللي يتصدّر مع الإعدادات؟")
                .setMessage("بيتصدّر بس اللي في القايمة دي:\n"
                        + "• التطبيق نفسه (ملف APK).\n"
                        + "• إعداداتك من القايمة المسموح بيها بس.\n"
                        + "• قوايم التشغيل اللي عملتها.\n"
                        + "• المفضلة وسجل التشغيل.\n"
                        + "• قائمة الانتظار اللي واقفة دلوقتي.\n\n"
                        + "مش بيتصدّر: مسارات المجلدات اللي على جهازك، ولا صور الأغلفة المخصصة، "
                        + "ولا الكلمات اللي كتبتها بإيدك، ولا أي حاجة شبه كلمة سر.")
                .setPositiveButton("اختار مكان الحفظ", (d, w) -> startFullExport())
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void startFullExport() {
        String vn = "";
        try { vn = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Throwable ignored) {}
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/zip")
                .putExtra(Intent.EXTRA_TITLE, "nagham-" + vn + "-export.zip");
        try {
            startActivityForResult(i, REQ_FULL_EXPORT);
        } catch (Throwable t) {
            Toast.makeText(this, "مفيش تطبيق على الجهاز بيحفظ ملفات", Toast.LENGTH_LONG).show();
        }
    }

    private void writeFullExport(final android.net.Uri uri) {
        Toast.makeText(this, "بيجهّز الملف...", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String err = null;
            int applied = 0, refused = 0;
            try {
                exportkit.Counts counts = NaghamExport.writeTo(this, uri);
                applied = counts.applied;
                refused = counts.refused();
            } catch (Throwable t) {
                err = String.valueOf(t.getMessage());
            }
            final String e = err;
            final int a = applied, r = refused;
            runOnUiThread(() -> {
                if (e != null) {
                    Toast.makeText(this, "مقدرتش أحفظ الملف: " + e, Toast.LENGTH_LONG).show();
                    return;
                }
                new AlertDialog.Builder(this)
                        .setTitle("اتحفظ الملف")
                        .setMessage("الملف فيه: التطبيق نفسه، و" + a + " إعداد، وقوايم التشغيل، "
                                + "والمفضلة، وسجل التشغيل، وقائمة الانتظار.\n"
                                + "اتجاهل " + r + " حقل مش بيتنقل.\n\n"
                                + "الملف غير مشفّر. احفظه في مكان آمن.")
                        .setPositiveButton("تم", null)
                        .show();
            });
        }).start();
    }

    private void wireBrowseChips() {
        View aa = findViewById(R.id.chip_album_artist);
        if (aa != null) aa.setOnClickListener(v -> {
            groupField = 1;
            groupValue = null;
            setMode(M_ARTISTS);
        });
        View co = findViewById(R.id.chip_composer);
        if (co != null) co.setOnClickListener(v -> {
            groupField = 2;
            groupValue = null;
            setMode(M_ARTISTS);
        });
        View sort = findViewById(R.id.btn_sort);
        if (sort != null) sort.setOnClickListener(v -> showSortDialog());
    }

    private void showSortDialog() {
        if (mode == M_ARTISTS) {
            String[] opts = {"بالاسم (أ - ي)", "الأكثر أغاني الأول", "الأكثر ألبومات الأول"};
            new AlertDialog.Builder(this)
                    .setTitle("ترتيب " + groupNoun())
                    .setSingleChoiceItems(opts, prefs().getInt("sort_groups", 0), (d, w) -> {
                        prefs().edit().putInt("sort_groups", w).apply();
                        d.dismiss();
                        refreshRows();
                    })
                    .setNegativeButton("إلغاء", null)
                    .show();
        } else if (mode == M_GROUP_ALBUMS) {
            String[] opts = {"بالاسم (أ - ي)", "الأكثر أغاني الأول", "الأحدث سنة الأول"};
            new AlertDialog.Builder(this)
                    .setTitle("ترتيب ألبومات " + groupValue)
                    .setSingleChoiceItems(opts, prefs().getInt("sort_group_albums", 0), (d, w) -> {
                        prefs().edit().putInt("sort_group_albums", w).apply();
                        d.dismiss();
                        refreshRows();
                    })
                    .setNegativeButton("إلغاء", null)
                    .show();
        }
    }

    private float npZoom = 0f;
    private android.animation.ValueAnimator zoomAnim;

    /** smooth zoom: the cover shrinks and rises while the words grow */
    private void animateNpZoom(final float target) {
        if (zoomAnim != null) zoomAnim.cancel();
        final float from = npZoom;
        if (Math.abs(target - from) < 0.01f) return;
        zoomAnim = android.animation.ValueAnimator.ofFloat(from, target);
        zoomAnim.setDuration(220);
        zoomAnim.addUpdateListener(a -> {
            npZoom = (float) a.getAnimatedValue();
            applyNpZoom();
        });
        zoomAnim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                npZoom = target;
                applyNpZoom();
                prefs().edit().putFloat("np_zoom", npZoom).apply();
            }
        });
        zoomAnim.start();
    }

    private void wireZoomButton() {
        Button z = findViewById(R.id.btn_zoom);
        if (z == null) return;
        z.setOnClickListener(v -> {
            float next = npZoom < 0.25f ? 0.55f : (npZoom < 0.8f ? 1f : 0f);
            animateNpZoom(next);
            Toast.makeText(this, next == 0f ? "حجم عادي" : (next < 0.8f ? "كلمات أكبر" : "أكبر حجم للكلمات"),
                    Toast.LENGTH_SHORT).show();
        });
    }

    /** pinch on the player page: the cover rises and shrinks while the words grow */
    private void applyNpZoom() {
        View art = findViewById(R.id.art);
        TextView lyr = findViewById(R.id.np_lyric);
        TextView meta = findViewById(R.id.np_meta);
        TextView pls = findViewById(R.id.np_playlists);
        if (art != null) {
            float sc = 1f - 0.42f * npZoom;
            art.setScaleX(sc);
            art.setScaleY(sc);
            art.setTranslationY(-dp(70) * npZoom);
        }
        if (lyr != null) {
            lyr.setTextSize(16f + 10f * npZoom);
            lyr.setMaxLines(npZoom > 0.4f ? 5 : 4);
        }
        if (meta != null) meta.setTextSize(13f + 3f * npZoom);
        if (pls != null) {
            pls.setTextSize(12f + 2f * npZoom);
            // at the biggest sizes the playlists line gives its room to the words
            if (npZoom > 0.55f) pls.setVisibility(View.GONE);
            else if (pls.getText() != null && pls.getText().length() > 0) pls.setVisibility(View.VISIBLE);
        }
    }

    /** swipe up on the player page = next song, swipe down = previous song */
    private void attachPlayerSwipe() {
        View page = findViewById(R.id.page_player);
        if (page == null) return;
        final android.view.ScaleGestureDetector sgd = new android.view.ScaleGestureDetector(this,
                new android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override public boolean onScale(android.view.ScaleGestureDetector d) {
                        float next = npZoom + (d.getScaleFactor() - 1f) * 1.4f;
                        if (next < 0f) next = 0f;
                        if (next > 1f) next = 1f;
                        npZoom = next;
                        applyNpZoom();
                        return true;
                    }

                    @Override public void onScaleEnd(android.view.ScaleGestureDetector d) {
                        prefs().edit().putFloat("np_zoom", npZoom).apply();
                    }
                });
        final android.view.GestureDetector gd = new android.view.GestureDetector(this,
                new android.view.GestureDetector.SimpleOnGestureListener() {
                    @Override public boolean onDown(android.view.MotionEvent e) { return true; }

                    @Override public boolean onDoubleTap(android.view.MotionEvent e) {
                        npZoom = npZoom > 0.2f ? 0f : 0.9f;
                        applyNpZoom();
                        prefs().edit().putFloat("np_zoom", npZoom).apply();
                        return true;
                    }

                    @Override public boolean onFling(android.view.MotionEvent e1, android.view.MotionEvent e2,
                                                     float vx, float vy) {
                        if (e1 == null || e2 == null || svc == null) return false;
                        float dy = e2.getY() - e1.getY();
                        float dx = e2.getX() - e1.getX();
                        if (Math.abs(dy) < dp(70) || Math.abs(dy) < Math.abs(dx) * 1.4f) return false;
                        if (dy < 0) {
                            svc.next();
                            Toast.makeText(MainActivity.this, "التالي", Toast.LENGTH_SHORT).show();
                        } else {
                            svc.prev();
                            Toast.makeText(MainActivity.this, "السابق", Toast.LENGTH_SHORT).show();
                        }
                        return true;
                    }
                });
        page.setOnTouchListener((v, e) -> {
            sgd.onTouchEvent(e);
            if (sgd.isInProgress()) return true;
            return gd.onTouchEvent(e);
        });
    }

    private void markChip() {
        if (isGroupMode()) {
            View aa = findViewById(R.id.chip_album_artist);
            if (aa != null) aa.setBackgroundColor(groupField == 1 ? 0xFF7C4DFF : 0xFF2A2A3E);
            View co = findViewById(R.id.chip_composer);
            if (co != null) co.setBackgroundColor(groupField == 2 ? 0xFF7C4DFF : 0xFF2A2A3E);
        }
        int[] ids = {R.id.chip_all, R.id.chip_folders, R.id.chip_recent, R.id.chip_fav,
                R.id.chip_most, R.id.chip_least, R.id.chip_playlists, R.id.chip_queue};
        int[] modes = {M_ALL, M_FOLDERS, M_RECENT, M_FAV, M_MOST, M_LEAST, M_PLAYLISTS, M_QUEUE};
        for (int i = 0; i < ids.length; i++) {
            boolean active = modes[i] == mode
                    || (mode == M_FOLDER_SONGS && modes[i] == M_FOLDERS)
                    || (mode == M_PLAYLIST_SONGS && modes[i] == M_PLAYLISTS);
            findViewById(ids[i]).setBackgroundColor(active ? 0xFF7C4DFF : 0xFF2A2A3E);
        }
    }

    // ---------- rows building ----------
    private void refreshRows() {
        albumMerge = prefs().getString("album_merge", "name_aa");
        markChip();
        String q = ((EditText) findViewById(R.id.search)).getText().toString().trim().toLowerCase();
        TextView status = findViewById(R.id.list_status);
        filtered.clear();
        folderRows.clear();
        playlistRows.clear();
        browseRows.clear();

        switch (mode) {
            case M_ARTIST: {
                List<Song> b = new ArrayList<>();
                String who = groupValue != null ? groupValue : artistFilter;
                for (Song s : songs) if (fieldOf(s).equals(who)) b.add(s);
                baseFilter(b, q);
                status.setText("أغاني " + who + " (" + filtered.size() + ") — اضغط مطولًا على أغنية لخياراتها");
                break;
            }
            case M_ALL: baseFilter(songs, q); break;
            case M_RECENT: {
                List<Song> b = new ArrayList<>(songs);
                b.sort((x, y) -> Long.compare(y.dateAddedSec, x.dateAddedSec));
                baseFilter(b, q);
                status.setText("المضاف حديثًا (" + filtered.size() + ")");
                break;
            }
            case M_FAV: {
                Set<String> fav = LibraryStore.getFavorites(this);
                List<Song> b = new ArrayList<>();
                for (Song s : songs) if (fav.contains(s.contentUri)) b.add(s);
                baseFilter(b, q);
                status.setText(filtered.isEmpty() ? "مفيش مفضلة لسه. اضغط القلب في شاشة التشغيل." : "المفضلة (" + filtered.size() + ")");
                break;
            }
            case M_MOST: {
                List<Song> b = new ArrayList<>();
                for (Song s : songs) if (LibraryStore.getCount(this, s.contentUri) > 0) b.add(s);
                b.sort((x, y) -> Integer.compare(LibraryStore.getCount(this, y.contentUri), LibraryStore.getCount(this, x.contentUri)));
                baseFilter(b, q);
                status.setText(filtered.isEmpty() ? "شغّل أغاني الأول عشان يظهر هنا الأكثر تشغيلًا." : "الأكثر تشغيلًا (" + filtered.size() + ")");
                break;
            }
            case M_RECENTLY_PLAYED: {
                List<Song> b = new ArrayList<>();
                for (Song s : songs) if (LibraryStore.getLastPlayed(this, s.contentUri) > 0) b.add(s);
                b.sort((x, y) -> Long.compare(LibraryStore.getLastPlayed(this, y.contentUri),
                        LibraryStore.getLastPlayed(this, x.contentUri)));
                baseFilter(b, q);
                status.setText(filtered.isEmpty()
                        ? "لسه مفيش أغاني اتشغلت. شغّل أي أغنية وهتلاقيها هنا."
                        : "اتشغلت حديثًا (" + filtered.size() + ")");
                break;
            }
            case M_ARTISTS: {
                grpSongs.clear();
                grpAlbums.clear();
                grpDur.clear();
                grpFirst.clear();
                java.util.HashMap<String, java.util.LinkedHashSet<String>> alb = new java.util.HashMap<>();
                for (Song s : songs) {
                    String n = fieldOf(s);
                    Integer c = grpSongs.get(n);
                    grpSongs.put(n, c == null ? 1 : c + 1);
                    Long d = grpDur.get(n);
                    grpDur.put(n, d == null ? s.durationMs : d + s.durationMs);
                    if (!grpFirst.containsKey(n)) grpFirst.put(n, s);
                    java.util.LinkedHashSet<String> set = alb.get(n);
                    if (set == null) { set = new java.util.LinkedHashSet<>(); alb.put(n, set); }
                    set.add(albumOf(s));
                }
                for (java.util.Map.Entry<String, java.util.LinkedHashSet<String>> e : alb.entrySet())
                    grpAlbums.put(e.getKey(), e.getValue().size());
                List<String> names = new ArrayList<>(grpSongs.keySet());
                int sg = prefs().getInt("sort_groups", 0);
                if (sg == 1) names.sort((x, y) -> Integer.compare(grpSongs.get(y), grpSongs.get(x)));
                else if (sg == 2) names.sort((x, y) -> Integer.compare(grpAlbums.get(y), grpAlbums.get(x)));
                else java.util.Collections.sort(names);
                for (String n : names) if (q.isEmpty() || n.toLowerCase().contains(q)) browseRows.add(n);
                status.setText(browseRows.isEmpty()
                        ? (groupField == 2 ? "مفيش ملحنين لسه." : "مفيش فنانين لسه.")
                        : groupNoun() + " (" + browseRows.size() + ") — اضغط على أي اسم تشوف ألبوماته");
                break;
            }
            case M_GROUP_ALBUMS: {
                grpSongs.clear();
                grpAlbums.clear();
                grpDur.clear();
                grpFirst.clear();
                List<Song> g = songsOfGroup(groupValue);
                java.util.LinkedHashMap<String, List<Song>> map = new java.util.LinkedHashMap<>();
                for (Song s : g) {
                    String a = albumOf(s);
                    List<Song> l = map.get(a);
                    if (l == null) { l = new ArrayList<>(); map.put(a, l); }
                    l.add(s);
                }
                List<String> names = new ArrayList<>(map.keySet());
                int sa = prefs().getInt("sort_group_albums", 0);
                if (sa == 1) names.sort((x, y) -> Integer.compare(map.get(y).size(), map.get(x).size()));
                else if (sa == 2) names.sort((x, y) -> Integer.compare(yearOf(map.get(y)), yearOf(map.get(x))));
                else java.util.Collections.sort(names);
                if (q.isEmpty()) browseRows.add(ALL_ROW);
                long total = 0;
                for (String n : names) {
                    List<Song> l = map.get(n);
                    grpSongs.put(n, l.size());
                    long d = 0;
                    for (Song s : l) d += s.durationMs;
                    grpDur.put(n, d);
                    grpFirst.put(n, l.get(0));
                    total += d;
                    if (q.isEmpty() || n.toLowerCase().contains(q)) browseRows.add(n);
                }
                grpSongs.put(ALL_ROW, g.size());
                grpAlbums.put(ALL_ROW, names.size());
                grpDur.put(ALL_ROW, total);
                if (!g.isEmpty()) grpFirst.put(ALL_ROW, g.get(0));
                status.setText(groupValue + " — " + names.size() + " ألبوم، " + g.size() + " أغنية");
                break;
            }
            case M_GROUP_ALBUM_SONGS: {
                List<Song> b = new ArrayList<>();
                for (Song s : songs) if (fieldOf(s).equals(groupValue) && albumOf(s).equals(openAlbum)) b.add(s);
                baseFilter(b, q);
                status.setText(openAlbum + " — " + groupValue + " (" + filtered.size() + ") — اضغط مطولًا على أغنية لخياراتها");
                break;
            }
            case M_ALBUMS: {
                grpSongs.clear();
                grpAlbums.clear();
                grpDur.clear();
                grpFirst.clear();
                java.util.HashMap<String, Integer> artists = new java.util.HashMap<>();
                Set<String> names = new java.util.TreeSet<>();
                for (Song s : songs) {
                    String a = albumOf(s);
                    names.add(a);
                    Integer c = grpSongs.get(a);
                    grpSongs.put(a, c == null ? 1 : c + 1);
                    Long d = grpDur.get(a);
                    grpDur.put(a, d == null ? s.durationMs : d + s.durationMs);
                    if (!grpFirst.containsKey(a)) grpFirst.put(a, s);
                    Integer an = artists.get(a);
                    artists.put(a, an == null ? 1 : an + 1);
                }
                grpAlbums.putAll(artists);
                for (String n : names) if (q.isEmpty() || n.toLowerCase().contains(q)) browseRows.add(n);
                status.setText(browseRows.isEmpty() ? "مفيش ألبومات لسه." : "الألبومات (" + browseRows.size() + ")");
                break;
            }
            case M_ALBUM_SONGS: {
                List<Song> b = new ArrayList<>();
                for (Song s : songs) if (albumOf(s).equals(openAlbum)) b.add(s);
                baseFilter(b, q);
                status.setText(openAlbum + " (" + filtered.size() + ") — اضغط مطولًا على أغنية لخياراتها");
                break;
            }
            case M_LEAST: {
                List<Song> b = new ArrayList<>(songs);
                b.sort((x, y) -> Integer.compare(LibraryStore.getCount(this, x.contentUri), LibraryStore.getCount(this, y.contentUri)));
                baseFilter(b, q);
                status.setText("الأقل تشغيلًا (" + filtered.size() + ")");
                break;
            }
            case M_FOLDERS: {
                Set<String> dirs = new java.util.TreeSet<>();
                for (Song s : songs) {
                    if (s.dataPath == null) continue;
                    File p = new File(s.dataPath).getParentFile();
                    if (p != null) dirs.add(p.getAbsolutePath());
                }
                for (String d : dirs) {
                    if (q.isEmpty() || new File(d).getName().toLowerCase().contains(q)) folderRows.add(d);
                }
                status.setText(folderRows.isEmpty() ? "مفيش مجلدات فيها أغاني." : "المجلدات (" + folderRows.size() + ")");
                break;
            }
            case M_PLAYLISTS: {
                playlistRows.add("＋ قائمة جديدة");
                playlistRows.add("⬆ استيراد قائمة من ملف");
                for (String n : LibraryStore.getPlaylistNames(this)) {
                    if (q.isEmpty() || n.toLowerCase().contains(q)) playlistRows.add(n);
                }
                status.setText("قوائم التشغيل — اضغط مطولًا على قائمة لخيارات أكتر");
                break;
            }
            case M_QUEUE: {
                if (PlayerService.playlist != null) filtered.addAll(PlayerService.playlist);
                status.setText(filtered.isEmpty() ? "مفيش قائمة تشغيل حالية." : "قائمة التشغيل الحالية (" + filtered.size() + ")");
                break;
            }
            case M_FOLDER_SONGS: {
                List<Song> b = new ArrayList<>();
                for (Song s : songs) {
                    if (s.dataPath != null && s.dataPath.startsWith(openFolder + "/")) b.add(s);
                }
                baseFilter(b, q);
                status.setText(new File(openFolder).getName() + " (" + filtered.size() + ")");
                break;
            }
            case M_PLAYLIST_SONGS: {
                List<String> uris = LibraryStore.getPlaylist(this, openPlaylist);
                List<Song> b = new ArrayList<>();
                for (String u : uris) {
                    Song s = findByUri(u);
                    if (s != null) b.add(s);
                }
                baseFilter(b, q);
                status.setText(openPlaylist + " (" + filtered.size() + ") — اضغط مطولًا على أغنية لخياراتها");
                break;
            }
        }
        if (mode == M_ALL) status.setText(songs.isEmpty() ? "مفيش أغاني. راجع مجلدات الأغاني من القايمة ☰"
                : "كل الأغاني (" + filtered.size() + ") — اضغط مطولًا على أي أغنية لخياراتها");
        Button sortBtn = findViewById(R.id.btn_sort);
        if (sortBtn != null) {
            if (mode == M_ARTISTS) {
                sortBtn.setText("⇅ ترتيب " + groupNoun());
                sortBtn.setVisibility(View.VISIBLE);
            } else if (mode == M_GROUP_ALBUMS) {
                sortBtn.setText("⇅ ترتيب ألبومات " + groupNounOne());
                sortBtn.setVisibility(View.VISIBLE);
            } else {
                sortBtn.setVisibility(View.GONE);
            }
        }
        Button addAll = findViewById(R.id.btn_add_all_pl);
        if (addAll != null) {
            if (mode == M_FOLDER_SONGS) {
                addAll.setText("＋ أضف كل أغاني المجلد لقائمة");
                addAll.setVisibility(View.VISIBLE);
            } else if (mode == M_ARTIST) {
                addAll.setText("＋ أضف كل أغاني الفنان لقائمة");
                addAll.setVisibility(View.VISIBLE);
            } else if (mode == M_ALBUM_SONGS) {
                addAll.setText("＋ أضف كل أغاني الألبوم لقائمة");
                addAll.setVisibility(View.VISIBLE);
            } else {
                addAll.setVisibility(View.GONE);
            }
        }
        adapter.notifyDataSetChanged();
    }

    private void baseFilter(List<Song> base, String q) {
        for (Song s : base) {
            if (q.isEmpty() || s.title.toLowerCase().contains(q) || s.displayArtist().toLowerCase().contains(q))
                filtered.add(s);
        }
    }

    private Song findByUri(String uri) {
        for (Song s : allSongs) if (s.contentUri.equals(uri)) return s;
        return null;
    }

    // ---------- row clicks ----------
    private void onRowClick(int pos) {
        switch (mode) {
            case M_FOLDERS:
                if (pos >= 0 && pos < folderRows.size()) {
                    openFolder = folderRows.get(pos);
                    mode = M_FOLDER_SONGS;
                    refreshRows();
                }
                return;
            case M_PLAYLISTS:
                if (pos == 0) { showNewPlaylistDialog(); return; }
                if (pos == 1) { pickPlaylistImport(); return; }
                if (pos > 1 && pos < playlistRows.size()) {
                    openPlaylist = playlistRows.get(pos);
                    mode = M_PLAYLIST_SONGS;
                    refreshRows();
                }
                return;
            case M_QUEUE:
                if (pos >= 0 && pos < filtered.size()) playList(new ArrayList<>(filtered), pos, false);
                return;
            case M_ARTISTS:
                if (pos >= 0 && pos < browseRows.size()) {
                    groupValue = browseRows.get(pos);
                    artistFilter = groupValue;
                    mode = M_GROUP_ALBUMS;
                    refreshRows();
                }
                return;
            case M_GROUP_ALBUMS:
                if (pos >= 0 && pos < browseRows.size()) {
                    String pick = browseRows.get(pos);
                    if (ALL_ROW.equals(pick)) {
                        mode = M_ARTIST;
                    } else {
                        openAlbum = pick;
                        mode = M_GROUP_ALBUM_SONGS;
                    }
                    refreshRows();
                }
                return;
            case M_ALBUMS:
                if (pos >= 0 && pos < browseRows.size()) {
                    openAlbum = browseRows.get(pos);
                    mode = M_ALBUM_SONGS;
                    refreshRows();
                }
                return;
            default:
                if (pos >= 0 && pos < filtered.size()) playList(new ArrayList<>(filtered), pos, true);
        }
    }

    private boolean onRowLongClick(int pos) {
        if (mode == M_PLAYLISTS && pos > 1 && pos < playlistRows.size()) {
            String name = playlistRows.get(pos);
            String[] opts = {"حط صورة للقائمة", "جيب صورة للقائمة من الإنترنت", "تصدير القائمة (ملف m3u)", "امسح القائمة"};
            new AlertDialog.Builder(this)
                    .setTitle("قائمة «" + name + "»")
                    .setItems(opts, (d, w) -> {
                        if (w == 0) pickPlaylistArt(name);
                        else if (w == 1) fetchArtistArt(null, name, name);
                        else if (w == 2) exportPlaylist(name);
                        else confirmDeletePlaylist(name);
                    })
                    .setNegativeButton("إلغاء", null)
                    .show();
            return true;
        }
        if (mode == M_PLAYLISTS && pos >= 0 && pos <= 1) return true;
        if (mode == M_FOLDERS && pos >= 0 && pos < folderRows.size()) {
            final String path = folderRows.get(pos);
            final List<Song> tracks = new ArrayList<>();
            for (Song s : songs) if (s.dataPath != null && s.dataPath.startsWith(path + "/")) tracks.add(s);
            final String folderName = new File(path).getName();
            String[] allKeys = FolderMenuSpec.keys();
            String[] allLabels = FolderMenuSpec.labels();
            Set<String> enabled = prefs().getStringSet("folder_menu", null);
            List<String> keys = new ArrayList<>();
            List<String> labels = new ArrayList<>();
            for (int i = 0; i < allKeys.length; i++) {
                if (!FolderMenuSupport.isSupported(allKeys[i])) continue;
                if (enabled != null && !enabled.contains(allKeys[i])) continue;
                keys.add(allKeys[i]);
                labels.add(allLabels[i]);
            }
            new AlertDialog.Builder(this)
                    .setTitle(folderName + " (" + tracks.size() + " أغنية)")
                    .setItems(labels.toArray(new String[0]), (d, w) -> {
                        if (tracks.isEmpty()) { Toast.makeText(this, "المجلد فاضي", Toast.LENGTH_SHORT).show(); return; }
                        folderMenuAction(keys.get(w), path, tracks, folderName);
                    })
                    .setNegativeButton("إلغاء", null)
                    .show();
            return true;
        }
        if (mode == M_PLAYLIST_SONGS && pos >= 0 && pos < filtered.size()) {
            Song s = filtered.get(pos);
            String[] opts = {"نقل لموضع تاني...", "شيل من القائمة", "خيارات الأغنية (معلومات/مسح/نقل...)"};
            new AlertDialog.Builder(this)
                    .setTitle(s.title)
                    .setItems(opts, (d, w) -> {
                        if (w == 0) showMoveDialog(pos);
                        else if (w == 2) showSongOptions(s);
                        else {
                            new AlertDialog.Builder(this)
                                    .setTitle("تشيل «" + s.title + "» من «" + openPlaylist + "»؟")
                                    .setPositiveButton("شيل", (dd, ww) -> {
                                        LibraryStore.removeFromPlaylist(this, openPlaylist, s.contentUri);
                                        Toast.makeText(this, "اتشالت من «" + openPlaylist + "»", Toast.LENGTH_SHORT).show();
                                        refreshRows();
                                    })
                                    .setNegativeButton("إلغاء", null)
                                    .show();
                        }
                    })
                    .setNegativeButton("إلغاء", null)
                    .show();
            return true;
        }
        if (mode == M_QUEUE && pos >= 0 && pos < filtered.size()) {
            final Song s = filtered.get(pos);
            final int row = pos;
            new AlertDialog.Builder(this)
                    .setTitle(s.title)
                    .setItems(new String[]{"شيل من قائمة الانتظار", "امسح قائمة الانتظار كلها", "خيارات الأغنية (معلومات/مسح/نقل...)"},
                            (d, w) -> {
                                if (w == 0) {
                                    new AlertDialog.Builder(this)
                                            .setTitle("تشيل «" + s.title + "» من قائمة الانتظار؟")
                                            .setMessage("هتتشال من ترتيب التشغيل الحالي. الملف نفسه مش هيتحذف.")
                                            .setPositiveButton("شيل", (dd, ww) -> {
                                                if (svc != null) svc.removeFromQueue(row);
                                                Toast.makeText(this, "اتشالت من قائمة الانتظار", Toast.LENGTH_SHORT).show();
                                                refreshRows();
                                            })
                                            .setNegativeButton("إلغاء", null)
                                            .show();
                                } else if (w == 1) {
                                    new AlertDialog.Builder(this)
                                            .setTitle("تمسح قائمة الانتظار كلها؟")
                                            .setMessage("التشغيل هيقف والقائمة هتفضى. الأغاني نفسها مش هتتحذف.")
                                            .setPositiveButton("امسح", (dd, ww) -> {
                                                if (svc != null) svc.clearQueue();
                                                refreshRows();
                                            })
                                            .setNegativeButton("إلغاء", null)
                                            .show();
                                } else {
                                    showSongOptions(s);
                                }
                            })
                    .setNegativeButton("إلغاء", null)
                    .show();
            return true;
        }
        // song lists: long-press = song options
        if (pos >= 0 && pos < filtered.size() && (mode == M_ALL || mode == M_RECENT || mode == M_FAV
                || mode == M_MOST || mode == M_LEAST || mode == M_FOLDER_SONGS || mode == M_QUEUE)) {
            showSongOptions(filtered.get(pos));
            return true;
        }
        return false;
    }

    private void confirmDeletePlaylist(String name) {
        new AlertDialog.Builder(this)
                .setTitle("مسح قائمة «" + name + "»؟")
                .setPositiveButton("امسح", (d, w) -> { LibraryStore.deletePlaylist(this, name); refreshRows(); })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void showMoveDialog(int filteredPos) {
        List<String> uris = LibraryStore.getPlaylist(this, openPlaylist);
        int from = uris.indexOf(filtered.get(filteredPos).contentUri);
        if (from < 0) return;
        final EditText in = new EditText(this);
        in.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        in.setHint("من 1 لحد " + uris.size());
        new AlertDialog.Builder(this)
                .setTitle("نقل لموضع رقم (دلوقتي " + (from + 1) + ")")
                .setView(in)
                .setPositiveButton("نقل", (d, w) -> {
                    try {
                        int to = Integer.parseInt(in.getText().toString().trim()) - 1;
                        if (to < 0 || to >= uris.size()) {
                            Toast.makeText(this, "الرقم لازم يكون بين 1 و " + uris.size(), Toast.LENGTH_SHORT).show();
                            return;
                        }
                        LibraryStore.moveInPlaylist(this, openPlaylist, from, to);
                        refreshRows();
                    } catch (NumberFormatException e) {
                        Toast.makeText(this, "اكتب رقم صحيح", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    // ---------- playlist artwork ----------
    private String pendingArtPlaylist = null;
    private final java.util.Map<String, android.graphics.Bitmap> plArtCache = new java.util.HashMap<>();

    private void pickPlaylistArt(String name) {
        pendingArtPlaylist = name;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*");
        startActivityForResult(i, 12);
    }

    private void onPlaylistArtPicked(android.net.Uri u) {
        String name = pendingArtPlaylist;
        pendingArtPlaylist = null;
        if (name == null || u == null) return;
        new Thread(() -> {
            try {
                android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeStream(
                        getContentResolver().openInputStream(u));
                if (bmp == null) throw new Exception("decode");
                File dir = new File(getFilesDir(), "playlist_art");
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                File f = new File(dir, "pl" + Math.abs(name.hashCode()) + ".jpg");
                java.io.FileOutputStream fos = new java.io.FileOutputStream(f);
                bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, fos);
                fos.close();
                LibraryStore.setPlaylistArt(this, name, f.getAbsolutePath());
                plArtCache.remove(name);
                runOnUiThread(() -> {
                    Toast.makeText(this, "اتحطت صورة لقائمة «" + name + "»", Toast.LENGTH_SHORT).show();
                    refreshRows();
                });
            } catch (Throwable t) {
                runOnUiThread(() -> Toast.makeText(this, "مش قادر أستخدم الصورة دي", Toast.LENGTH_SHORT).show());
            }
        }).start();
    }

    private android.graphics.Bitmap playlistArtBitmap(String name) {
        if (plArtCache.containsKey(name)) return plArtCache.get(name);
        android.graphics.Bitmap b = null;
        String path = LibraryStore.getPlaylistArt(this, name);
        if (path != null) {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inSampleSize = 4;
            b = android.graphics.BitmapFactory.decodeFile(path, o);
        }
        plArtCache.put(name, b);
        return b;
    }

    // ---------- playlist export / import ----------
    private void exportPlaylist(String name) {
        if (Build.VERSION.SDK_INT < 29
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            pendingExportPlaylist = name;
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 13);
            return;
        }
        new Thread(() -> {
            List<String> uris = LibraryStore.getPlaylist(this, name);
            String where = PlaylistIO.exportM3u(this, name, allSongs, uris);
            runOnUiThread(() -> Toast.makeText(this,
                    where != null ? "اتصدّرت في: " + where : "التصدير فشل",
                    Toast.LENGTH_LONG).show());
        }).start();
    }

    private String pendingExportPlaylist = null;

    private void pickPlaylistImport() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*");
        startActivityForResult(i, 11);
    }

    // ---------- artist artwork from the internet (Deezer), always confirmed by hand ----------
    private void fetchArtistArt(final Song song, final String playlist, final String queryIn) {
        final String query = queryIn == null ? "" : queryIn.trim();
        if (query.length() < 2) {
            Toast.makeText(this, "مفيش اسم فنان أدوّر بيه", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(this, "بيدوّر على صورة...", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            ArtistArt.Result r;
            byte[] img = null;
            java.io.File cached = ArtistArt.cached(this, query);
            if (cached != null) {
                r = new ArtistArt.Result();
                r.found = true;
                r.fromCache = true;
                r.matchedName = query;
                r.reason = "صورة محفوظة على الجهاز من قبل";
                img = readBytes(cached);
            } else {
                r = ArtistArt.searchDeep(query, song != null ? song.title : null);
                if (r.found) img = ArtistArt.download(r.pictureUrl);
            }
            final ArtistArt.Result fr = r;
            final byte[] fi = img;
            runOnUiThread(() -> {
                if (!fr.found || fi == null) {
                    String why = !fr.found ? fr.reason : "التنزيل فشل";
                    Toast.makeText(this, "مفيش صورة: " + why, Toast.LENGTH_LONG).show();
                    return;
                }
                showArtConfirm(song, playlist, query, fr, fi);
            });
        }).start();
    }

    private byte[] readBytes(java.io.File f) {
        try {
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            try {
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                return bo.toByteArray();
            } finally {
                in.close();
            }
        } catch (Throwable t) {
            return null;
        }
    }

    private void showArtConfirm(final Song song, final String playlist, final String query,
                                final ArtistArt.Result r, final byte[] img) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(12), dp(16), dp(4));

        ImageView iv = new ImageView(this);
        android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeByteArray(img, 0, img.length);
        if (bmp != null) iv.setImageBitmap(bmp);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(210)));
        box.addView(iv);

        TextView tv = new TextView(this);
        tv.setTextSize(13);
        tv.setTextColor(0xFFB0B0C0);
        tv.setPadding(0, dp(10), 0, 0);
        StringBuilder sb = new StringBuilder();
        sb.append("لقينا: ").append(r.matchedName);
        if (r.source != null && !r.source.isEmpty()) sb.append(" — ").append(r.source);
        if (r.fans >= 1000) sb.append(" • ").append(r.fans / 1000).append("K متابع");
        sb.append("\n").append(r.reason);
        boolean replacing = (song != null && song.art != null) || (playlist != null && playlistArtBitmap(playlist) != null);
        if (replacing) sb.append("\nهيستبدل الصورة الحالية.");
        tv.setText(sb.toString());
        box.addView(tv);

        new AlertDialog.Builder(this)
                .setTitle(song != null ? song.title : ("قائمة «" + playlist + "»"))
                .setView(box)
                .setPositiveButton("تمام، استخدمها", (d, w) -> applyArt(song, playlist, query, img))
                .setNeutralButton("اسم تاني", (d, w) -> askArtistName(song, playlist, query))
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void askArtistName(final Song song, final String playlist, String current) {
        final EditText et = new EditText(this);
        et.setText(current);
        et.setHint("اسم الفنان");
        new AlertDialog.Builder(this)
                .setTitle("دوّر باسم تاني")
                .setView(et)
                .setPositiveButton("دوّر", (d, w) -> fetchArtistArt(song, playlist, et.getText().toString()))
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void applyArt(final Song song, final String playlist, final String query, final byte[] img) {
        final String path = ArtistArt.save(this, query, img);
        if (path == null) {
            Toast.makeText(this, "مقدرتش أحفظ الصورة", Toast.LENGTH_LONG).show();
            return;
        }
        if (song != null) {
            LibraryStore.setCover(this, song.contentUri, path);
            new Thread(() -> {
                MusicLibrary.loadDetails(this, song);
                runOnUiThread(() -> {
                    refreshRows();
                    if (bound && svc != null && svc.current() != null && svc.current().contentUri.equals(song.contentUri)) {
                        refreshPlayerUi();
                    }
                    Toast.makeText(this, "اتحفظت صورة الفنان", Toast.LENGTH_SHORT).show();
                });
            }).start();
        } else if (playlist != null) {
            LibraryStore.setPlaylistArt(this, playlist, path);
            refreshRows();
            Toast.makeText(this, "اتحفظت صورة القائمة", Toast.LENGTH_SHORT).show();
        }
    }

    // ---------- playlist import from another app (m3u / m3u8 / pls) ----------
    private static final int REQ_SAVE_MISSING = 33;
    private java.util.List<String> pendingMissing;
    private String pendingMissingName;

    private void onPlaylistFilePicked(final android.net.Uri u) {
        if (u == null) return;
        Toast.makeText(this, "بيقرأ الملف...", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            final PlaylistParser.Result parsed = PlaylistIO.readPlaylists(this, u);
            final String displayName = displayNameOf(u);
            runOnUiThread(() -> {
                if (parsed == null) {
                    Toast.makeText(this, "مقدرتش أقرأ الملف", Toast.LENGTH_LONG).show();
                    return;
                }
                if (parsed.totalEntries() == 0) {
                    String extra = parsed.skippedStreams > 0
                            ? " فيه " + parsed.skippedStreams + " لينك إنترنت، وده مش أغنية على الجهاز." : "";
                    Toast.makeText(this, "الملف (" + parsed.format + " / " + parsed.encoding
                            + ") مفيهوش مسارات أغاني مفهومة." + extra, Toast.LENGTH_LONG).show();
                    return;
                }
                if (parsed.playlists.size() > 1) showPlaylistChooser(parsed, displayName);
                else startImportFor(parsed.playlists.get(0), displayName, parsed);
            });
        }).start();
    }

    private String rawDisplayName(android.net.Uri u) {
        String name = null;
        try (android.database.Cursor c = getContentResolver().query(u, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int ni = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (ni >= 0) name = c.getString(ni);
            }
        } catch (Throwable ignored) {}
        if (name == null) name = u.getLastPathSegment();
        if (name == null) name = "قائمة مستوردة";
        return name;
    }

    private String displayNameOf(android.net.Uri u) {
        String n = rawDisplayName(u);
        int dot = n.lastIndexOf('.');
        return dot > 0 ? n.substring(0, dot) : n;
    }

    private void showPlaylistChooser(final PlaylistParser.Result parsed, final String displayName) {
        String[] items = new String[parsed.playlists.size() + 1];
        items[0] = "استوردهم كلهم (" + parsed.playlists.size() + " قائمة، " + parsed.totalEntries() + " عنصر)";
        for (int i = 0; i < parsed.playlists.size(); i++) {
            PlaylistParser.Playlist p = parsed.playlists.get(i);
            String nm = (p.name == null || p.name.trim().isEmpty()) ? ("قائمة " + (i + 1)) : p.name.trim();
            items[i + 1] = nm + " (" + p.entries.size() + " عنصر)";
        }
        new AlertDialog.Builder(this)
                .setTitle("الملف فيه " + parsed.playlists.size() + " قوائم — اختار")
                .setItems(items, (d, w) -> {
                    if (w == 0) importAll(parsed, displayName);
                    else startImportFor(parsed.playlists.get(w - 1), displayName, parsed);
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void importAll(final PlaylistParser.Result parsed, final String displayName) {
        new Thread(() -> {
            final List<PlaylistIO.ImportResult> results = new ArrayList<>();
            final List<String> names = new ArrayList<>();
            for (int i = 0; i < parsed.playlists.size(); i++) {
                PlaylistParser.Playlist p = parsed.playlists.get(i);
                String nm = (p.name == null || p.name.trim().isEmpty())
                        ? displayName + " " + (i + 1) : p.name.trim();
                PlaylistIO.ImportResult r = PlaylistIO.matchPlaylist(p, allSongs);
                if (!r.uris.isEmpty()) LibraryStore.replacePlaylist(this, nm, r.uris);
                if (!r.looseUris.isEmpty()) LibraryStore.replacePlaylist(this, nm + " (تقريبي)", r.looseUris);
                if (!r.missingRaw.isEmpty()) PendingTracks.addAll(this, nm, r.missing, r.missingRaw);
                names.add(nm);
                results.add(r);
            }
            runOnUiThread(() -> {
                refreshRows();
                int t = 0, st = 0, lo = 0;
                List<String> missing = new ArrayList<>();
                for (PlaylistIO.ImportResult r : results) {
                    t += r.total; st += r.strict; lo += r.loose;
                    missing.addAll(r.missing);
                }
                showImportSummary(names.size() + " قوائم", t, st, lo, missing, null, parsed);
            });
        }).start();
    }

    private void startImportFor(final PlaylistParser.Playlist p, final String displayName,
                                final PlaylistParser.Result parsed) {
        String suggested = (p.name != null && !p.name.trim().isEmpty()) ? p.name.trim() : displayName;
        final EditText in = new EditText(this);
        in.setText(suggested);
        in.setHint("اسم القائمة");
        new AlertDialog.Builder(this)
                .setTitle("اسم القائمة الجديدة")
                .setView(in)
                .setPositiveButton("استيراد", (d, w) -> {
                    String nm = in.getText().toString().trim();
                    if (nm.isEmpty()) return;
                    if (LibraryStore.getPlaylistNames(this).contains(nm)) askAppendOrNew(p, nm, parsed);
                    else doImportPlaylist(p, nm, false, parsed);
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void askAppendOrNew(final PlaylistParser.Playlist p, final String nm,
                                final PlaylistParser.Result parsed) {
        new AlertDialog.Builder(this)
                .setTitle("«" + nm + "» موجودة")
                .setItems(new String[]{"ضيف الأغاني عليها", "استبدل اللي فيها", "اختار اسم تاني"}, (d, w) -> {
                    if (w == 0) doImportPlaylist(p, nm, true, parsed);
                    else if (w == 1) doImportPlaylist(p, nm, false, parsed);
                    else startImportFor(p, nm, parsed);
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void doImportPlaylist(final PlaylistParser.Playlist p, final String name, final boolean append,
                                  final PlaylistParser.Result parsed) {
        Toast.makeText(this, "بيطابق الأغاني مع مكتبتك...", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            final PlaylistIO.ImportResult r = PlaylistIO.matchPlaylist(p, allSongs);
            if (append) {
                List<String> have = new ArrayList<>(LibraryStore.getPlaylist(this, name));
                for (String u : r.uris) if (!have.contains(u)) have.add(u);
                LibraryStore.replacePlaylist(this, name, have);
            } else if (!r.uris.isEmpty()) {
                LibraryStore.replacePlaylist(this, name, r.uris);
            }
            final String looseName = name + " (تقريبي)";
            if (!r.looseUris.isEmpty()) LibraryStore.replacePlaylist(this, looseName, r.looseUris);
            if (!r.missingRaw.isEmpty()) PendingTracks.addAll(this, name, r.missing, r.missingRaw);
            runOnUiThread(() -> {
                refreshRows();
                showImportSummary(name, r.total, r.strict, r.loose, r.missing,
                        r.looseUris.isEmpty() ? null : looseName, parsed);
            });
        }).start();
    }

    private void showImportSummary(final String title, int total, int strict, int loose,
                                   List<String> missing, final String looseName,
                                   final PlaylistParser.Result parsed) {
        StringBuilder sb = new StringBuilder();
        sb.append("اتقرأ: ").append(total).append(" عنصر\n");
        sb.append("اتطابق بدقة: ").append(strict).append("\n");
        sb.append("تطابق تقريبي: ").append(loose);
        if (looseName != null) sb.append("  \u2190  «").append(looseName).append("»");
        sb.append("\n");
        sb.append("مش موجود: ").append(missing.size());
        if (parsed != null && parsed.encoding != null && !parsed.encoding.isEmpty()) {
            sb.append("\n\nالترميز: ").append(parsed.encoding).append(" • الصيغة: ").append(parsed.format);
            if (parsed.skippedStreams > 0)
                sb.append("\nاتشال ").append(parsed.skippedStreams).append(" لينك إنترنت (مش أغنية على الجهاز)");
        }
        if (!missing.isEmpty()) {
            sb.append("\n\nالناقص:\n");
            int max = Math.min(missing.size(), 25);
            for (int i = 0; i < max; i++) sb.append("• ").append(missing.get(i)).append("\n");
            if (missing.size() > max) sb.append("• و").append(missing.size() - max).append(" كمان");
            sb.append("\n\nمحفوظين في «اللي ما اتلاقاش» من القايمة، وتقدر تربط كل واحد بملف من هناك.");
        }
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle("نتيجة الاستيراد: " + title)
                .setMessage(sb.toString().trim())
                .setPositiveButton("تم", null);
        if (looseName != null) {
            b.setNeutralButton("ادمج التقريبي", (d, w) -> {
                List<String> main = new ArrayList<>(LibraryStore.getPlaylist(this, title));
                for (String u : LibraryStore.getPlaylist(this, looseName)) if (!main.contains(u)) main.add(u);
                LibraryStore.replacePlaylist(this, title, main);
                LibraryStore.deletePlaylist(this, looseName);
                Toast.makeText(this, "اتدمجت في «" + title + "»", Toast.LENGTH_SHORT).show();
                refreshRows();
            });
        }
        if (!missing.isEmpty()) {
            b.setNegativeButton("افتح اللي ما اتلاقاش", (d, w) ->
                    startActivity(new Intent(this, UnmatchedActivity.class)));
        }
        b.show();
    }

    private void saveMissingFile(String playlistName, List<String> lines) {
        if (lines.isEmpty()) return;
        pendingMissing = new ArrayList<>(lines);
        pendingMissingName = playlistName;
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TITLE, "nagham-missing-" + playlistName + ".txt");
        try {
            startActivityForResult(i, REQ_SAVE_MISSING);
        } catch (Throwable t) {
            Toast.makeText(this, "مفيش تطبيق على الجهاز بيحفظ ملفات", Toast.LENGTH_LONG).show();
        }
    }

    private void writeMissingFile(final android.net.Uri uri) {
        final List<String> lines = pendingMissing;
        if (lines == null) return;
        new Thread(() -> {
            String err = null;
            try {
                java.io.OutputStream os = getContentResolver().openOutputStream(uri, "wt");
                if (os == null) throw new java.io.IOException("مفيش صلاحية كتابة على المكان ده");
                try {
                    StringBuilder sb = new StringBuilder();
                    for (String l : lines) sb.append(l).append('\n');
                    os.write(sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    os.flush();
                } finally { os.close(); }
            } catch (Throwable t) { err = String.valueOf(t.getMessage()); }
            final String e = err;
            runOnUiThread(() -> Toast.makeText(this, e == null
                    ? "اتحفظت " + lines.size() + " أغنية ناقصة في ملف"
                    : "مقدرتش أحفظ الملف: " + e, Toast.LENGTH_LONG).show());
        }).start();
    }

    // ---------- playing ----------
    private String lastSourceKey;

    /** identifies which list the user started, so a repeat start can be recognised */
    private String currentSourceKey() {
        if (mode == M_PLAYLIST_SONGS) return "pl:" + openPlaylist;
        if (mode == M_FOLDER_SONGS) return "folder:" + openFolder;
        if (mode == M_GROUP_ALBUM_SONGS) return "galbum:" + groupValue + "|" + openAlbum;
        if (mode == M_ALBUM_SONGS) return "album:" + openAlbum;
        if (mode == M_ARTIST) return "artist:" + (groupValue != null ? groupValue : artistFilter);
        if (mode == M_FAV) return "fav";
        if (mode == M_MOST || mode == M_LEAST || mode == M_RECENT || mode == M_RECENTLY_PLAYED
                || mode == M_ALL) return "mode:" + mode;
        return "other:" + mode;
    }

    private void playList(List<Song> base, int tappedIdx, boolean applyOrder) {
        if (base.isEmpty()) return;
        String key = currentSourceKey();
        boolean sameQueue = key.equals(lastSourceKey) && svc != null && svc.current() != null;
        if (sameQueue && !prefs().getBoolean("replace_same_queue", true)) {
            // the same list is already the queue: just bring it up and jump to the tapped song
            List<Song> cur = PlayerService.playlist;
            if (cur != null) {
                int at = -1;
                for (int i = 0; i < cur.size(); i++)
                    if (cur.get(i).contentUri.equals(base.get(tappedIdx).contentUri)) { at = i; break; }
                if (at >= 0) {
                    startServiceCompat(new Intent(this, PlayerService.class)
                            .setAction(PlayerService.A_PLAY_INDEX).putExtra("i", at));
                    ((ViewFlipper) findViewById(R.id.flipper)).setDisplayedChild(1);
                    h.postDelayed(this::refreshPlayerUi, 400);
                    return;
                }
            }
        }
        lastSourceKey = key;
        Song tapped = base.get(tappedIdx);
        List<Song> built = new ArrayList<>(base);
        String pm = prefs().getString("playmode", "folder");
        if (prefs().getBoolean("shuffle_all", false) && applyOrder && !"shuffle".equals(pm)) pm = "shuffle";
        if (applyOrder) {
            if ("name".equals(pm)) {
                built.sort((x, y) -> x.title.toLowerCase().compareTo(y.title.toLowerCase()));
            } else if ("shuffle".equals(pm)) {
                built.remove(tapped);
                Collections.shuffle(built);
                built.add(0, tapped);
            }
        }
        int idx = built.indexOf(tapped);
        PlayerService.playlist = built;
        Intent i = new Intent(this, PlayerService.class).setAction(PlayerService.A_PLAY_INDEX).putExtra("i", idx);
        startServiceCompat(i);
        ((ViewFlipper) findViewById(R.id.flipper)).setDisplayedChild(1);
        h.postDelayed(this::refreshPlayerUi, 400);
    }

    private boolean landedOnPlayer = false;

    /** open the app straight on the player page (setting-free: Sam asked for it) */
    private void showPlayerPage() {
        ViewFlipper f = findViewById(R.id.flipper);
        if (f != null && f.getDisplayedChild() != 1) f.setDisplayedChild(1);
        landedOnPlayer = true;
    }

    /**
     * Restores the last queue from storage. Works on a cold start too: it reads the saved
     * state first and only then starts the player service, so nothing here waits on a
     * service that is not running yet (force-close, reboot).
     */
    private void tryRestoreLast() {
        if (restored || allSongs.isEmpty()) return;
        if (svc != null && svc.current() != null) {
            // the service is alive and already playing: never clobber it, just land on the player
            restored = true;
            showPlayerPage();
            return;
        }
        restored = true;
        List<String> uris = LibraryStore.getLastUris(this);
        if (uris == null) return;
        int savedIdx = LibraryStore.getLastIndex(this);
        String savedUri = LibraryStore.getLastUri(this);
        List<Song> pl = new ArrayList<>();
        int idx = savedIdx;                      // start from the saved position, not from zero
        for (int k = 0; k < uris.size(); k++) {
            Song s = findByUri(uris.get(k));
            if (s == null) {
                if (k < savedIdx) idx--;
                continue;
            }
            pl.add(s);
        }
        if (pl.isEmpty()) return;
        // the song itself is the reliable anchor: if it is still in the queue, land on it
        int pos = LibraryStore.getLastPos(this);
        if (savedUri != null && !savedUri.isEmpty()) {
            int at = -1;
            for (int k = 0; k < pl.size(); k++) {
                if (savedUri.equals(pl.get(k).contentUri)) { at = k; break; }
            }
            if (at >= 0) idx = at;
            else pos = 0;                        // that song is gone: do not apply its second to another one
        }
        if (idx < 0) idx = 0;
        if (idx >= pl.size()) idx = pl.size() - 1;
        PlayerService.playlist = pl;
        Intent i = new Intent(this, PlayerService.class).setAction(PlayerService.A_RESTORE)
                .putExtra("i", idx)
                .putExtra("pos", pos);
        startServiceCompat(i);
        showPlayerPage();
        h.postDelayed(this::refreshPlayerUi, 600);
    }

    // ---------- player tools ----------
    private void setupPlayerTools() {
        findViewById(R.id.btn_fav).setOnClickListener(v -> {
            if (!bound || svc == null || svc.current() == null) return;
            boolean now = LibraryStore.toggleFavorite(this, svc.current().contentUri);
            updateFavButton();
            Toast.makeText(this, now ? "اتضافت للمفضلة ❤" : "اتشالت من المفضلة", Toast.LENGTH_SHORT).show();
        });
        findViewById(R.id.btn_repeat).setOnClickListener(v -> cycleRepeat());
        findViewById(R.id.btn_order).setOnClickListener(v -> cycleOrder());
        findViewById(R.id.btn_speed).setOnClickListener(v -> showSpeedDialog());
        updateRepeatButton();
        updateOrderButton();
        updateSpeedButton();
    }

    private void updateFavButton() {
        ImageButton b = findViewById(R.id.btn_fav);
        if (bound && svc != null && svc.current() != null && LibraryStore.isFavorite(this, svc.current().contentUri)) {
            b.setImageResource(R.drawable.ic_heart_filled);
        } else {
            b.setImageResource(R.drawable.ic_heart);
        }
    }

    private void cycleRepeat() {
        String cur = prefs().getString("repeat", "all");
        String next = "all".equals(cur) ? "one" : ("one".equals(cur) ? "off" : "all");
        prefs().edit().putString("repeat", next).apply();
        updateRepeatButton();
        String label = "all".equals(next) ? "تكرار القايمة كلها" : ("one".equals(next) ? "تكرار الأغنية دي بس" : "التكرار مقفول (هيقف في آخر القايمة)");
        Toast.makeText(this, label, Toast.LENGTH_SHORT).show();
    }

    private void updateRepeatButton() {
        ImageButton b = findViewById(R.id.btn_repeat);
        String cur = prefs().getString("repeat", "all");
        if ("one".equals(cur)) {
            b.setImageResource(R.drawable.ic_repeat_one);
            b.clearColorFilter();
        } else {
            b.setImageResource(R.drawable.ic_repeat);
            if ("off".equals(cur)) b.setColorFilter(0xFF555566); else b.clearColorFilter();
        }
    }

    private void cycleOrder() {
        String cur = prefs().getString("playmode", "folder");
        String next = "folder".equals(cur) ? "name" : ("name".equals(cur) ? "shuffle" : "folder");
        prefs().edit().putString("playmode", next).apply();
        updateOrderButton();
        if (bound && svc != null && svc.current() != null) svc.applyOrderMode(next);
        String label = "folder".equals(next) ? "الترتيب: زي المجلد/القايمة (من أول أغنية جديدة تختارها)" : ("name".equals(next) ? "الترتيب: أبجدي — اتطبق على القايمة الحالية" : "الترتيب: عشوائي 🔀 — القايمة الحالية اتخلطت دلوقتي");
        Toast.makeText(this, label, Toast.LENGTH_LONG).show();
    }

    private void updateOrderButton() {
        ImageButton b = findViewById(R.id.btn_order);
        String cur = prefs().getString("playmode", "folder");
        b.setImageResource("shuffle".equals(cur) ? R.drawable.ic_shuffle : R.drawable.ic_sort);
        if (!"folder".equals(cur)) b.setColorFilter(0xFF7C4DFF); else b.clearColorFilter();
    }

    private void showVolumeDialog() {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        SeekBar sb = new SeekBar(this);
        sb.setMax(am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        sb.setProgress(am.getStreamVolume(AudioManager.STREAM_MUSIC));
        sb.setPadding(40, 30, 40, 30);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (fromUser) am.setStreamVolume(AudioManager.STREAM_MUSIC, p, 0);
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        new AlertDialog.Builder(this).setTitle("مستوى الصوت").setView(sb).setPositiveButton("تم", null).show();
    }

    private void showSpeedDialog() {
        String[] labels = {"0.75x", "1.0x (عادي)", "1.25x", "1.5x", "2.0x"};
        float[] vals = {0.75f, 1f, 1.25f, 1.5f, 2f};
        new AlertDialog.Builder(this).setTitle("سرعة التشغيل").setItems(labels, (d, w) -> {
            if (bound && svc != null) svc.setSpeed(vals[w]);
            prefs().edit().putFloat("speed", vals[w]).apply();
            updateSpeedButton();
        }).show();
    }

    private void updateSpeedButton() {
        ((Button) findViewById(R.id.btn_speed)).setText(String.format(java.util.Locale.US, "%.2gx", prefs().getFloat("speed", 1f)));
    }

    private void showTimerDialog() {
        long rem = bound && svc != null ? svc.sleepRemainingMs() : 0;
        String title = rem > 0 ? ("مؤقت النوم — فاضل " + (rem / 60000 + 1) + " دقيقة") : "مؤقت النوم";
        String[] labels = {"5 دقائق", "10 دقائق", "15 دقيقة", "30 دقيقة", "60 دقيقة", "إلغاء المؤقت"};
        int[] mins = {5, 10, 15, 30, 60, 0};
        new AlertDialog.Builder(this).setTitle(title).setItems(labels, (d, w) -> {
            if (!bound || svc == null) return;
            if (mins[w] == 0) {
                svc.cancelSleepTimer();
                Toast.makeText(this, "المؤقت اتلغى", Toast.LENGTH_SHORT).show();
            } else {
                svc.setSleepTimer(mins[w]);
                Toast.makeText(this, "هيقفل التشغيل بعد " + mins[w] + " دقيقة 😴", Toast.LENGTH_SHORT).show();
            }
        }).show();
    }

    private void showNewPlaylistDialog() {
        EditText et = new EditText(this);
        et.setHint("اسم القائمة الجديدة");
        new AlertDialog.Builder(this).setTitle("قائمة جديدة").setView(et)
                .setPositiveButton("إنشاء", (d, w) -> {
                    String n = et.getText().toString().trim();
                    if (n.isEmpty()) return;
                    LibraryStore.createPlaylist(this, n);
                    refreshRows();
                    Toast.makeText(this, "اتعملت «" + n + "»", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("إلغاء", null).show();
    }

    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }

    private void updatePlaylistsLine(Song s) {
        TextView tv = findViewById(R.id.np_playlists);
        if (tv == null || s == null) return;
        List<String> names = LibraryStore.playlistsContaining(this, s.contentUri);
        if (names.isEmpty()) {
            tv.setVisibility(View.GONE);
            return;
        }
        StringBuilder sb = new StringBuilder("في قوائم: ");
        for (int i = 0; i < names.size(); i++) {
            if (i > 0) sb.append("، ");
            sb.append(names.get(i));
        }
        tv.setText(sb.toString());
        tv.setTextColor(0xFFD6C9EE);
        tv.setVisibility(npZoom > 0.55f ? View.GONE : View.VISIBLE);
    }

    private void showAddToPlaylist() {
        if (!bound || svc == null || svc.current() == null) return;
        buildAddToPlaylistDialog(svc.current());
    }

    private void refreshPlaylistsLine(Song s) {
        if (bound && svc != null && svc.current() == s) updatePlaylistsLine(s);
    }

    private void buildAddToPlaylistDialog(final Song cur) {
        final List<String> names = LibraryStore.getPlaylistNames(this);
        final List<String> has = LibraryStore.playlistsContaining(this, cur.contentUri);
        final AlertDialog[] dlg = new AlertDialog[1];

        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12), dp(6), dp(12), dp(6));
        sv.addView(box);

        TextView newRow = new TextView(this);
        newRow.setText("＋ قائمة جديدة...");
        newRow.setTextSize(15);
        newRow.setTextColor(0xFF9C7CFF);
        newRow.setPadding(dp(10), dp(14), dp(10), dp(14));
        newRow.setOnClickListener(v -> {
            if (dlg[0] != null) dlg[0].dismiss();
            EditText et = new EditText(this);
            et.setHint("اسم القائمة الجديدة");
            new AlertDialog.Builder(this).setTitle("قائمة جديدة").setView(et)
                    .setPositiveButton("إنشاء وإضافة", (dd, ww) -> {
                        String n = et.getText().toString().trim();
                        if (n.isEmpty()) return;
                        LibraryStore.createPlaylist(this, n);
                        LibraryStore.addToPlaylist(this, n, cur.contentUri);
                        Toast.makeText(this, "اتضافت لـ«" + n + "»", Toast.LENGTH_SHORT).show();
                        buildAddToPlaylistDialog(cur);
                        refreshPlaylistsLine(cur);
                    })
                    .setNegativeButton("إلغاء", null).show();
        });
        box.addView(newRow);

        if (names.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("مفيش قوائم لسه — اعمل واحدة من فوق");
            empty.setTextSize(13);
            empty.setTextColor(0xFF8A8AA0);
            empty.setPadding(dp(10), dp(6), dp(10), dp(12));
            box.addView(empty);
        }

        for (final String name : names) {
            final boolean inside = has.contains(name);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), 0, dp(10), 0);
            row.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            TextView label = new TextView(this);
            label.setText(name);
            label.setTextSize(15);
            label.setSingleLine(true);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            label.setLayoutParams(lp);
            label.setPadding(0, dp(13), 0, dp(13));
            row.addView(label);

            TextView check = new TextView(this);
            check.setText(inside ? "✓" : "");
            check.setTextColor(0xFF4CAF50);
            check.setTextSize(17);
            check.setPadding(dp(4), 0, dp(4), 0);
            row.addView(check);

            if (inside) {
                TextView rm = new TextView(this);
                rm.setText("✕");
                rm.setTextColor(0xFFFF6B6B);
                rm.setTextSize(17);
                rm.setGravity(android.view.Gravity.CENTER);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(dp(38), dp(38));
                rlp.setMarginStart(dp(4));
                rm.setLayoutParams(rlp);
                rm.setOnClickListener(v -> {
                    LibraryStore.removeFromPlaylist(this, name, cur.contentUri);
                    Toast.makeText(this, "اتشالت من «" + name + "»", Toast.LENGTH_SHORT).show();
                    if (dlg[0] != null) dlg[0].dismiss();
                    buildAddToPlaylistDialog(cur);
                    refreshPlaylistsLine(cur);
                });
                row.addView(rm);
            }

            label.setOnClickListener(v -> {
                if (inside) {
                    Toast.makeText(this, "موجودة في «" + name + "» خلاص", Toast.LENGTH_SHORT).show();
                    return;
                }
                LibraryStore.addToPlaylist(this, name, cur.contentUri);
                Toast.makeText(this, "اتضافت لـ«" + name + "»", Toast.LENGTH_SHORT).show();
                if (dlg[0] != null) dlg[0].dismiss();
                buildAddToPlaylistDialog(cur);
                refreshPlaylistsLine(cur);
            });

            box.addView(row);
        }

        dlg[0] = new AlertDialog.Builder(this)
                .setTitle("«" + cur.title + "»")
                .setView(sv)
                .setNegativeButton("تم", null)
                .show();
    }

    // ---------- dropdown menu ----------
    private void setupMenu() {
        findViewById(R.id.btn_menu).setOnClickListener(v -> toggleMenu());
        findViewById(R.id.btn_menu_player).setOnClickListener(v -> toggleMenu());
        findViewById(R.id.btn_menu_lyrics).setOnClickListener(v -> toggleMenu());
        findViewById(R.id.menu_edit_current).setOnClickListener(v -> {
            toggleMenu();
            if (bound && svc != null && svc.current() != null) showEditTags(svc.current());
            else Toast.makeText(this, "مفيش أغنية شغالة", Toast.LENGTH_SHORT).show();
        });
        findViewById(R.id.menu_song_options).setOnClickListener(v -> {
            toggleMenu();
            if (bound && svc != null && svc.current() != null) showSongOptions(svc.current());
            else Toast.makeText(this, "مفيش أغنية شغالة", Toast.LENGTH_SHORT).show();
        });
        findViewById(R.id.menu_unmatched).setOnClickListener(v -> {
            toggleMenu();
            startActivity(new Intent(this, UnmatchedActivity.class));
        });
        findViewById(R.id.menu_backup_out).setOnClickListener(v -> { toggleMenu(); startBackupSave(); });
        findViewById(R.id.menu_backup_in).setOnClickListener(v -> { toggleMenu(); startBackupOpen(); });
        findViewById(R.id.menu_settings).setOnClickListener(v -> { toggleMenu(); openSettings(); });
        findViewById(R.id.menu_folders).setOnClickListener(v -> { toggleMenu(); openFolderPicker(); });
        findViewById(R.id.menu_scan).setOnClickListener(v -> {
            toggleMenu();
            Toast.makeText(this, "بيفحص الملفات...", Toast.LENGTH_SHORT).show();
            loadSongs();
        });
        findViewById(R.id.menu_add_pl).setOnClickListener(v -> { toggleMenu(); showAddToPlaylist(); });
        findViewById(R.id.menu_volume).setOnClickListener(v -> { toggleMenu(); showVolumeDialog(); });
        findViewById(R.id.menu_timer).setOnClickListener(v -> { toggleMenu(); showTimerDialog(); });
        findViewById(R.id.menu_eq).setOnClickListener(v -> { toggleMenu(); showEqualizer(); });
        findViewById(R.id.menu_download).setOnClickListener(v -> { toggleMenu(); showDownloadDialog(); });
        findViewById(R.id.menu_ytm).setOnClickListener(v -> { toggleMenu(); openYoutubeMusic(); });
        findViewById(R.id.menu_exit).setOnClickListener(v -> {
            toggleMenu();
            try { stopService(new Intent(this, PlayerService.class)); } catch (Throwable ignored) {}
            finish();
        });
    }

    private void toggleMenu() {
        View panel = findViewById(R.id.menu_panel);
        View scrim = findViewById(R.id.menu_scrim);
        int slide = getResources().getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL
                ? dp(40) : -dp(40);
        if (panel.getVisibility() == View.VISIBLE) {
            panel.animate().alpha(0f).translationX(slide).setDuration(140)
                    .withEndAction(() -> panel.setVisibility(View.GONE)).start();
            if (scrim != null) scrim.setVisibility(View.GONE);
        } else {
            int openMisses = PendingTracks.openCount(this);
            TextView um = findViewById(R.id.menu_unmatched);
            if (um != null) um.setText(openMisses > 0
                    ? "🧩 اللي ما اتلاقاش (" + openMisses + ")" : "🧩 اللي ما اتلاقاش");
            boolean hasSong = bound && svc != null && svc.current() != null;
            findViewById(R.id.menu_edit_current).setVisibility(hasSong ? View.VISIBLE : View.GONE);
            findViewById(R.id.menu_song_options).setVisibility(hasSong ? View.VISIBLE : View.GONE);
            if (scrim != null) {
                scrim.setVisibility(View.VISIBLE);
                scrim.setOnClickListener(v -> toggleMenu());
            }
            panel.setAlpha(0f);
            panel.setTranslationX(slide);
            panel.setVisibility(View.VISIBLE);
            panel.animate().alpha(1f).translationX(0f).setDuration(170).start();
        }
    }

    private void openFolderPicker() {
        try {
            startActivityForResult(new Intent(this, FolderPickerActivity.class), REQ_FOLDER_PICKER);
        } catch (Throwable t) {
            Toast.makeText(this, "مش قادر أفتح شاشة المجلدات: " + t.getClass().getSimpleName(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_FULL_EXPORT && res == RESULT_OK && data != null && data.getData() != null) {
            writeFullExport(data.getData());
            return;
        }
        if (req == REQ_BACKUP_SAVE && res == RESULT_OK && data != null && data.getData() != null) {
            writeBackupTo(data.getData());
            return;
        }
        if (req == REQ_BACKUP_OPEN && res == RESULT_OK && data != null && data.getData() != null) {
            readBackupFrom(data.getData());
            return;
        }
        if (req == REQ_SAVE_MISSING && res == RESULT_OK && data != null && data.getData() != null) {
            writeMissingFile(data.getData());
            return;
        }
        if (req == REQ_FOLDER_PICKER && res == RESULT_OK) {
            applyFolderFilter();
            Toast.makeText(this, "اتحفظت المجلدات. الأغاني: " + songs.size(), Toast.LENGTH_SHORT).show();
        } else if (req == 11 && res == RESULT_OK && data != null) {
            onPlaylistFilePicked(data.getData());
        } else if (req == 12 && res == RESULT_OK && data != null) {
            onPlaylistArtPicked(data.getData());
        } else if (req == REQ_COVER && res == RESULT_OK && data != null && data.getData() != null) {
            coverUri = data.getData();
            try (java.io.InputStream in = getContentResolver().openInputStream(coverUri)) {
                android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeStream(in);
                if (b != null && coverPreview != null) coverPreview.setImageBitmap(b);
            } catch (Throwable ignored) {}
        } else if (req == 15) {
            if (res == RESULT_OK) {
                Toast.makeText(this, "اتمسحت", Toast.LENGTH_SHORT).show();
                h.postDelayed(this::loadSongs, 500);
            } else {
                Toast.makeText(this, "المسح اتلغى", Toast.LENGTH_SHORT).show();
            }
            pendingDeleteSong = null;
        } else if (req == 16) {
            if (res == RESULT_OK && pendingWriteOp != null) {
                Runnable op = pendingWriteOp;
                new Thread(op).start();
            } else if (res != RESULT_OK) {
                Toast.makeText(this, "من غير موافقة النظام مش هينفع التعديل", Toast.LENGTH_SHORT).show();
            }
            pendingWriteOp = null;
        }
    }

    private void showAbout() {
        new AlertDialog.Builder(this)
                .setTitle("نغم")
                .setMessage("مشغّل موسيقى أوفلاين.\nالإصدار 2.42\n\n" +
                        "• أقسام: مجلدات، مضاف حديثًا، مفضلة، الأكثر والأقل تشغيلًا، قوائم تشغيل.\n" +
                        "• كلمات متزامنة مع ترجمة عربي.\n" +
                        "• مؤقت نوم، سرعة تشغيل، تكرار، عشوائي، معادل صوت.\n" +
                        "• تحكم من شاشة القفل بأشكال وألوان.\n\n" +
                        "اتعمل خصيصًا لسام.")
                .setPositiveButton("تم", null)
                .show();
    }

    private void openYoutubeMusic() {
        try {
            Intent i = getPackageManager().getLaunchIntentForPackage("com.google.android.apps.youtube.music");
            if (i != null) {
                startActivity(i);
            } else {
                new AlertDialog.Builder(this)
                        .setTitle("يوتيوب ميوزك")
                        .setMessage("يوتيوب ميوزك مش متسطب على التليفون.\n\nملحوظة: تشغيل يوتيوب ميوزك جوّه نغم مش ممكن تقنيًا وقانونيًا، لأن يوتيوب مابيسمحش للتطبيقات التانية بتشغيل مكتبته. تقدر تسطب تطبيق يوتيوب ميوزك الرسمي من متجر بلاي، والزر ده هيفتحهولك بضغطة واحدة.")
                        .setPositiveButton("تمام", null)
                        .show();
            }
        } catch (Throwable t) {
            Toast.makeText(this, "مش قادر أفتح يوتيوب ميوزك", Toast.LENGTH_SHORT).show();
        }
    }

    // ---------- equalizer ----------
    private void showEqualizer() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 24, 40, 24);

        TextView t0 = new TextView(this);
        t0.setText("مؤثرات");
        t0.setTextSize(16);
        t0.setTextColor(0xFF9C7CFF);
        box.addView(t0);

        final android.widget.CheckBox nc = new android.widget.CheckBox(this);
        nc.setText("نايت كور (أسرع + نغمة أعلى)");
        nc.setChecked(prefs().getBoolean("fx_nightcore", false));
        nc.setOnCheckedChangeListener((b, v) -> {
            prefs().edit().putBoolean("fx_nightcore", v).apply();
            if (bound && svc != null) svc.setNightcore(v);
        });
        box.addView(nc);

        final android.widget.CheckBox d8 = new android.widget.CheckBox(this);
        d8.setText("8D (الصوت بيلف حوالين ودانك — أحسن بالسماعات)");
        d8.setChecked(prefs().getBoolean("fx_8d", false));
        d8.setOnCheckedChangeListener((b, v) -> {
            prefs().edit().putBoolean("fx_8d", v).apply();
            if (bound && svc != null) svc.set8D(v);
        });
        box.addView(d8);

        TextView t1 = new TextView(this);
        t1.setText("نوع الصوت");
        t1.setPadding(0, 18, 0, 0);
        t1.setTextSize(16);
        box.addView(t1);

        String[] presets = bound && svc != null ? svc.getEqPresets() : new String[0];
        int currentPreset = prefs().getInt("eq_preset", -1);

        RadioGroup rg = new RadioGroup(this);
        android.widget.RadioButton off = new android.widget.RadioButton(this);
        off.setText("عادي (من غير تعديل)");
        off.setId(0);
        rg.addView(off);
        for (int i = 0; i < presets.length; i++) {
            android.widget.RadioButton rb = new android.widget.RadioButton(this);
            rb.setText(translatePreset(presets[i]));
            rb.setId(i + 1);
            rg.addView(rb);
        }
        rg.check(currentPreset < 0 ? 0 : currentPreset + 1);
        rg.setOnCheckedChangeListener((g, id) -> {
            int p = id - 1;
            prefs().edit().putInt("eq_preset", p).apply();
            if (bound && svc != null) svc.setEqPreset(p);
        });
        box.addView(rg);

        TextView t2 = new TextView(this);
        t2.setText("الباس (خفيف / تقيل)");
        t2.setTextSize(16);
        t2.setPadding(0, 20, 0, 4);
        box.addView(t2);

        LinearLayout bassRow = new LinearLayout(this);
        bassRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView light = new TextView(this); light.setText("خفيف");
        TextView heavy = new TextView(this); heavy.setText("تقيل");
        SeekBar bass = new SeekBar(this);
        bass.setMax(1000);
        bass.setProgress(prefs().getInt("bass_level", 0));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        bass.setLayoutParams(lp);
        bass.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                if (fromUser) {
                    prefs().edit().putInt("bass_level", p).apply();
                    if (bound && svc != null) svc.setBassLevel(p);
                }
            }
            public void onStartTrackingTouch(SeekBar sb) {}
            public void onStopTrackingTouch(SeekBar sb) {}
        });
        bassRow.addView(light);
        bassRow.addView(bass);
        bassRow.addView(heavy);
        box.addView(bassRow);

        if (presets.length == 0) {
            TextView note = new TextView(this);
            note.setText("شغّل أغنية الأول عشان أنواع الصوت الجاهزة تظهر. الباس شغال على طول.");
            note.setTextSize(13);
            note.setPadding(0, 16, 0, 0);
            box.addView(note);
        }

        new AlertDialog.Builder(this).setTitle("تعديل الصوت").setView(box).setPositiveButton("تم", null).show();
    }

    private String translatePreset(String p) {
        if (p == null) return "غير معروف";
        switch (p.toLowerCase()) {
            case "normal": return "عادي";
            case "classical": return "كلاسيك / بيانو";
            case "dance": return "دانس";
            case "flat": return "مستوي";
            case "folk": return "فولك";
            case "heavy metal": return "هيفي ميتال";
            case "hip hop": return "هيب هوب";
            case "jazz": return "جاز";
            case "pop": return "بوب";
            case "rock": return "روك";
            default: return p;
        }
    }

    // ---------- folder filter ----------
    private void applyFolderFilter() {
        Set<String> chosen = prefs().getStringSet("folders", new HashSet<>());
        songs.clear();
        Set<String> excluded = prefs().getStringSet("excluded_dirs", new HashSet<>());
        for (Song s : allSongs) {
            if (s.dataPath != null) {
                File pd = new File(s.dataPath).getParentFile();
                if (pd != null && excluded.contains(pd.getAbsolutePath())) continue;
            }
            if (FolderTree.selectsEverything(chosen)) { songs.add(s); continue; }
            if (s.dataPath != null) {
                File parent = new File(s.dataPath).getParentFile();
                if (parent != null && FolderTree.matches(chosen, parent.getAbsolutePath())) songs.add(s);
            }
        }
        refreshRows();
    }

    // ---------- plumbing ----------
    private void startServiceCompat(Intent i) {
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        } catch (Throwable t) {
            try { startService(i); } catch (Throwable ignored) {}
        }
    }

    private void send(String action) {
        try { startService(new Intent(this, PlayerService.class).setAction(action)); } catch (Throwable ignored) {}
        h.postDelayed(this::refreshPlayerUi, 250);
    }

    private void checkPermsAndLoad() {
        List<String> need = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.READ_MEDIA_AUDIO) != PackageManager.PERMISSION_GRANTED)
                need.add(Manifest.permission.READ_MEDIA_AUDIO);
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                need.add(Manifest.permission.POST_NOTIFICATIONS);
        } else {
            if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
                need.add(Manifest.permission.READ_EXTERNAL_STORAGE);
        }
        if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), 7);
        else loadSongs();
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        if (req == 10) {
            if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED && pendingDlUrl != null) {
                startDownload(pendingDlUrl, pendingDlQuality);
            }
            pendingDlUrl = null;
            pendingDlQuality = null;
            return;
        }
        if (req == 13) {
            if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED && pendingExportPlaylist != null) {
                exportPlaylist(pendingExportPlaylist);
            }
            pendingExportPlaylist = null;
            return;
        }
        if (req == 17) {
            // tag write: try either way, the in-app copy is the fallback if Android still says no
            Runnable op = pendingWriteOp;
            pendingWriteOp = null;
            if (op != null) new Thread(op).start();
            return;
        }
        loadSongs();
    }

    private android.database.ContentObserver mediaObserver;
    private final Handler mediaHandler = new Handler();
    private Runnable mediaRescan;

    /** watch MediaStore so new or removed files show up without a restart (setting: auto_scan) */
    private void registerMediaObserver() {
        if (mediaObserver != null) return;
        mediaObserver = new android.database.ContentObserver(mediaHandler) {
            @Override public void onChange(boolean selfChange) {
                if (mediaRescan != null) mediaHandler.removeCallbacks(mediaRescan);
                mediaRescan = () -> rescanQuietly();
                mediaHandler.postDelayed(mediaRescan, 2500);
            }
        };
        try {
            getContentResolver().registerContentObserver(
                    android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, mediaObserver);
        } catch (Throwable ignored) {}
    }

    private void unregisterMediaObserver() {
        if (mediaObserver == null) return;
        try { getContentResolver().unregisterContentObserver(mediaObserver); } catch (Throwable ignored) {}
        mediaObserver = null;
    }

    /** re-read the library without touching playback */
    private void rescanQuietly() {
        new Thread(() -> {
            List<Song> found = MusicLibrary.scan(this);
            runOnUiThread(() -> {
                ArtLoader.clear();
                allSongs = found;
                applyMetaOverrides(allSongs);
                applyFolderFilter();
                refreshRows();
            });
        }).start();
    }

    private String pendingPlayUri;

    private void loadSongs() {
        TextView status = findViewById(R.id.list_status);
        status.setText("بيحمّل الأغاني...");
        new Thread(() -> {
            List<Song> found = MusicLibrary.scan(this);
            runOnUiThread(() -> {
                ArtLoader.clear();
                allSongs = found;
                applyMetaOverrides(allSongs);
                applyFolderFilter();
                boolean hasPerm;
                if (Build.VERSION.SDK_INT >= 33) hasPerm = checkSelfPermission(Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED;
                else hasPerm = checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
                if (songs.isEmpty()) {
                    status.setText(hasPerm
                            ? "مفيش أغاني في المجلدات المختارة. راجع «مجلدات الأغاني» من القايمة ☰"
                            : "التطبيق محتاج إذن الوصول للملفات الصوتية. أعد فتح التطبيق واقبل الإذن.");
                }
                if (pendingPlayUri != null) {
                    Song target = findByUri(pendingPlayUri);
                    pendingPlayUri = null;
                    if (target != null) {
                        List<Song> one = new ArrayList<>();
                        one.add(target);
                        playList(one, 0, false);
                    }
                } else {
                    tryRestoreLast();
                }
            });
        }).start();
    }

    @Override protected void onStart() {
        super.onStart();
        bindService(new Intent(this, PlayerService.class), conn, Context.BIND_AUTO_CREATE);
        if (prefs().getBoolean("auto_scan", true)) registerMediaObserver();
    }

    @Override protected void onStop() {
        super.onStop();
        if (bound) { unbindService(conn); bound = false; }
    }

    private void startTicker() {
        h.postDelayed(new Runnable() {
            @Override public void run() {
                tick();
                h.postDelayed(this, 500);
            }
        }, 500);
    }

    private void tick() {
        if (!bound || svc == null) return;
        Song s = svc.current();
        if (s == null) return;

        if (svc.getIndex() != lastIndex) {
            lastIndex = svc.getIndex();
            refreshPlayerUi();
            loadInlineLyrics();
            if (mode == M_QUEUE) refreshRows();
        }

        if (!seeking) {
            WaveProgress wave = findViewById(R.id.wave);
            int dur = svc.duration();
            int pos = svc.position();
            if (wave != null) {
                wave.setPlaying(svc.isPlaying());
                if (dur > 0) wave.setProgress(pos / (float) dur);
            }
            ((TextView) findViewById(R.id.time_cur)).setText(fmt(pos));
            ((TextView) findViewById(R.id.time_total)).setText(fmt(dur));
        }

        ImageButton play = findViewById(R.id.btn_play);
        play.setImageResource(svc.isPlaying() ? R.drawable.ic_pause_dark : R.drawable.ic_play_dark);
        ImageButton miniPlay = findViewById(R.id.mini_play);
        miniPlay.setImageResource(svc.isPlaying() ? R.drawable.ic_pause : R.drawable.ic_play);

        updateFavButton();
        updateInlineLyrics(svc.position());
        updateNpLyric(svc.position());


        ArtView av = findViewById(R.id.art);
        av.setPlaying(svc.isPlaying());
        syncVisualizer();

        ViewFlipper f = findViewById(R.id.flipper);
        if (f.getDisplayedChild() == 2 && lyrics != null && lyrics.synced) {
            updateLyricsHighlight(svc.position());
        }
    }

    private void refreshPlayerUi() {
        if (!bound || svc == null) return;
        Song s = svc.current();
        View mini = findViewById(R.id.mini_player);
        if (s == null) { mini.setVisibility(View.GONE); return; }
        mini.setVisibility(View.VISIBLE);
        ((TextView) findViewById(R.id.mini_title)).setText(s.title);
        ((TextView) findViewById(R.id.mini_artist)).setText(s.displayArtist());

        ((TextView) findViewById(R.id.np_title)).setText(Names.title(this, s));
        if (!prefs().getBoolean("show_album_art", true)) {
            ArtView npa = findViewById(R.id.art);
            if (npa != null) npa.setArt(defaultArtBmp);
        }
        ((TextView) findViewById(R.id.np_artist)).setText(s.displayArtist());
        TextView plName = findViewById(R.id.np_pl_name);
        TextView plPos = findViewById(R.id.np_pl_pos);
        if (plName != null) plName.setText(currentSourceLabel());
        if (plPos != null) {
            int total = PlayerService.playlist != null ? PlayerService.playlist.size() : 0;
            plPos.setText(total > 0 ? ("أغنية " + (svc.getIndex() + 1) + " من " + total) : "");
        }
        ArtView art = findViewById(R.id.art);
        if (defaultArtBmp == null) {
            defaultArtBmp = android.graphics.BitmapFactory.decodeResource(getResources(), R.drawable.default_art);
        }
        art.setArt(s.art != null ? s.art : defaultArtBmp);

        applyArtColors(s);

        if (s.bitrateKbps < 0 || s.art == null) {
            new Thread(() -> {
                MusicLibrary.loadDetails(this, s);
                runOnUiThread(() -> {
                    if (bound && svc != null && svc.current() == s) {
                        updateSongMetaLine(s);
                        art.setArt(s.art != null ? s.art : defaultArtBmp);
                        applyArtColors(s);
                        svc.updateNotification();
                    }
                });
            }).start();
        }

        updateSongMetaLine(s);
        updatePlaylistsLine(s);

        TextView ls = findViewById(R.id.lyrics_song);
        if (ls != null) ls.setText(s.title + " - " + s.displayArtist());
        lyrics = null;
        translations = null;
        lyricsActiveIdx = -2;
        updateFavButton();
        updateSpeedButton();
    }

    private void applyArtColors(Song s) {
        ArtView av = findViewById(R.id.art);
        WaveProgress wave = findViewById(R.id.wave);
        ImageButton play = findViewById(R.id.btn_play);
        boolean dark = !"light".equals(prefs().getString("app_theme", "dark"));
        int base = s.artColor != 0 ? s.artColor : (dark ? 0xFF7C4DFF : 0xFF6A3DE8);
        applyPlayerGradient(base, dark);
        int accent = lighten(base);
        if (wave != null) wave.setColors(accent, dark ? 0x4DFFFFFF : 0x55000000);
        av.setWaveColor(accent);
        if (play != null) {
            play.setBackgroundResource(R.drawable.bg_play_pill);
            play.setBackgroundTintList(android.content.res.ColorStateList.valueOf(accent));
        }
        if (dark) {
            ((TextView) findViewById(R.id.np_artist)).setTextColor(0xFFE4D9F7);
            ((TextView) findViewById(R.id.np_meta)).setTextColor(0xFFD6C9EE);
            ((TextView) findViewById(R.id.np_pl_pos)).setTextColor(0xFFE0D2FA);
            ((TextView) findViewById(R.id.time_cur)).setTextColor(0xFFE4D9F7);
            ((TextView) findViewById(R.id.time_total)).setTextColor(0xFFE4D9F7);
        }
    }

    /** vertical gradient for the now-playing page, pulled from the cover colour */
    private void applyPlayerGradient(int base, boolean dark) {
        View page = findViewById(R.id.page_player);
        if (page == null) return;
        int top, mid, bot;
        if (dark) {
            top = blend(base, 0xFF171029, 0.78f);
            mid = blend(base, 0xFF120C1E, 0.55f);
            bot = 0xFF0A0810;
        } else {
            top = blend(base, 0xFFFFFFFF, 0.80f);
            mid = blend(base, 0xFFF4EFFF, 0.55f);
            bot = 0xFFFBF9FE;
        }
        page.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{top, mid, bot}));
    }

    /** mix colour a toward colour b by t (0..1) */
    private int blend(int a, int b, float t) {
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        int r = (int) (ar + (br - ar) * t), g = (int) (ag + (bg - ag) * t), bl = (int) (ab + (bb - ab) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    // ---------- art style + visualizer ----------
    private void applyArtStyle() {
        ArtView av = findViewById(R.id.art);
        SharedPreferences p = prefs();
        // one-time migration from the old single "art_style" value
        if (!p.contains("art_motion")) {
            String st = p.getString("art_style", "rotate_waves");
            boolean spinOld = st.startsWith("rotate");
            String motionOld = st.endsWith("waves") ? ArtView.MOTION_WAVES : ArtView.MOTION_NONE;
            p.edit().putBoolean("art_spin", spinOld).putString("art_motion", motionOld).apply();
        }
        boolean spin = p.getBoolean("art_spin", true);
        String motion = p.getString("art_motion", ArtView.MOTION_WAVES);
        if (!ArtView.MOTION_NONE.equals(motion)
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            // ask once; the style applies either way (synthetic animation if denied)
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 9);
        }
        av.setSquare(true);
        av.setSpin(spin);
        av.setMotion(motion);
        syncVisualizer();
    }

    private void syncVisualizer() {
        ArtView av = findViewById(R.id.art);
        if (!av.wantsWaves()) {
            if (visualizerSession != -1) { av.releaseVisualizer(); visualizerSession = -1; }
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return; // synthetic waves
        if (!bound || svc == null) return;
        int sid = svc.getAudioSessionId();
        if (sid > 0 && sid != visualizerSession) {
            av.attachVisualizer(sid);
            visualizerSession = sid;
        }
    }

    @Override protected void onDestroy() {
        unregisterMediaObserver();
        try { if (volReceiver != null) unregisterReceiver(volReceiver); } catch (Throwable ignored) {}
        try { unregisterReceiver(dlDone); } catch (Throwable ignored) {}
        try {
            ArtView av = findViewById(R.id.art);
            if (av != null) av.releaseVisualizer();
        } catch (Throwable ignored) {}
        try { unregisterReceiver(closedReceiver); } catch (Throwable ignored) {}
        super.onDestroy();
    }

    private String currentSourceLabel() {
        if (mode == M_QUEUE) return "قائمة الانتظار";
        if (mode == M_FAV) return "المفضلة";
        if (mode == M_PLAYLIST_SONGS && openPlaylist != null) return openPlaylist;
        if (mode == M_FOLDER_SONGS && openFolder != null) return new java.io.File(openFolder).getName();
        if (mode == M_ARTIST && artistFilter != null) return artistFilter;
        if (mode == M_RECENT) return "اتسمعت قريب";
        return "كل الأغاني";
    }

    private int darken(int c) {
        float f = 0.35f;
        return 0xFF000000 | ((int) (((c >> 16) & 0xFF) * f) << 16) | ((int) (((c >> 8) & 0xFF) * f) << 8) | (int) ((c & 0xFF) * f);
    }

    private int lighten(int c) {
        int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
        r = Math.min(255, r + 110); g = Math.min(255, g + 110); b = Math.min(255, b + 110);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    // ---------- inline lyrics ----------
    private LyricsStore.Lyrics inlineLyrics;

    /**
     * Tap = next / previous track. Hold = the song runs forward (or back) by however long
     * the button is held, in the direction of that button.
     */
    private void attachHoldSeek(final android.widget.ImageButton btn, final boolean forward) {
        btn.setOnTouchListener(new android.view.View.OnTouchListener() {
            private Runnable ticker;
            private long downAt;
            private int basePos;
            private boolean holding;

            @Override public boolean onTouch(android.view.View v, android.view.MotionEvent e) {
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        downAt = android.os.SystemClock.elapsedRealtime();
                        holding = true;
                        basePos = (bound && svc != null) ? svc.position() : 0;
                        ticker = new Runnable() {
                            @Override public void run() {
                                if (!holding || !bound || svc == null) return;
                                long held = android.os.SystemClock.elapsedRealtime() - downAt;
                                if (held < 400) { h.postDelayed(this, 100); return; }
                                int dur = Math.max(1, svc.duration());
                                int target = forward
                                        ? Math.min(dur, basePos + (int) held)
                                        : Math.max(0, basePos - (int) held);
                                svc.seekTo(target);
                                h.postDelayed(this, 180);
                            }
                        };
                        h.postDelayed(ticker, 400);
                        return true;
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL:
                        holding = false;
                        if (ticker != null) h.removeCallbacks(ticker);
                        long held = android.os.SystemClock.elapsedRealtime() - downAt;
                        if (held < 400 && prefs().getBoolean("nextprev_ffrw", false)) {
                            int secs = 30;
                            try { secs = Integer.parseInt(prefs().getString("ffrw_secs", "30")); } catch (Throwable ignored) {}
                            if (bound && svc != null) svc.seekBy(forward ? secs : -secs);
                            Toast.makeText(MainActivity.this,
                                    (forward ? "قدّمت " : "رجّعت ") + secs + " ثانية", Toast.LENGTH_SHORT).show();
                        } else if (held < 400) {
                            send(forward ? PlayerService.A_NEXT : PlayerService.A_PREV);
                        } else {
                            int secs = (int) Math.round(held / 1000.0);
                            if (secs < 1) secs = 1;
                            Toast.makeText(MainActivity.this,
                                    (forward ? "قدّمت " : "رجّعت ") + secs + " ثانية", Toast.LENGTH_SHORT).show();
                        }
                        return true;
                }
                return false;
            }
        });
    }

    // the lyric line under the artwork on the now-playing screen

    /** same colouring the lyrics page uses: the line being sung is highlighted, the next one is base */
    private CharSequence coloredInlineLyric(String text, String curLine) {
        int base = prefs().getInt("lyrics_color", 0xFFFFFFFF);
        // only fall back to a lighter default when he has not picked a highlight colour himself
        int hl = prefs().contains("lyrics_highlight")
                ? prefs().getInt("lyrics_highlight", 0xFFB9A6FF) : 0xFFB9A6FF;
        android.text.SpannableString ss = new android.text.SpannableString(text);
        if (curLine != null && !curLine.isEmpty() && text.startsWith(curLine)) {
            int end = Math.min(curLine.length(), text.length());
            ss.setSpan(new android.text.style.ForegroundColorSpan(hl), 0, end,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            ss.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, end,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            ss.setSpan(new android.text.style.RelativeSizeSpan(1.12f), 0, end,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (text.length() > end) {
                ss.setSpan(new android.text.style.ForegroundColorSpan(base), end, text.length(),
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        } else {
            ss.setSpan(new android.text.style.ForegroundColorSpan(base), 0, text.length(),
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return ss;
    }

    private void updateNpLyric(long posMs) {
        TextView tv = findViewById(R.id.np_lyric);
        if (tv == null) return;
        if (inlineLyrics == null || inlineLyrics.lines.isEmpty()) {
            tv.setVisibility(View.GONE);
            return;
        }
        String text;
        String curLine = "";
        if (inlineLyrics.synced) {
            int idx = LyricsStore.activeLine(inlineLyrics, posMs);
            curLine = idx >= 0 ? lineAt(idx) : "";
            String nxt = lineAt(idx + 1);
            text = curLine;
            if (!nxt.isEmpty()) text = text.isEmpty() ? nxt : text + "\n" + nxt;
        } else {
            StringBuilder sb = new StringBuilder();
            for (String l : inlineLyrics.lines) {
                if (l == null || l.trim().isEmpty()) continue;
                if (sb.length() > 0) { sb.append('\n'); break; }
                sb.append(l.trim());
            }
            text = sb.toString();
        }
        if (text.trim().isEmpty()) {
            tv.setVisibility(View.GONE);
            return;
        }
        tv.setText(coloredInlineLyric(text, curLine));
        tv.setVisibility(View.VISIBLE);
        tv.setOnClickListener(v -> {
            ViewFlipper f = findViewById(R.id.flipper);
            if (f.getDisplayedChild() != 2) f.setDisplayedChild(2);
        });
    }

    private void loadInlineLyrics() {
        if (!bound || svc == null || svc.current() == null) return;
        Song s = svc.current();
        new Thread(() -> {
            String lsrc = prefs().getString("lyrics_source", "auto");
            LyricsStore.Lyrics l = "online".equals(lsrc) ? null : LyricsStore.loadLocal(this, s);
            // auto-fetch on first play (respects the Wi-Fi-only setting)
            if ((l == null || l.lines.isEmpty())
                    && !"local".equals(lsrc)
                    && prefs().getBoolean("auto_lyrics", true)
                    && !LyricsStore.isTried(this, s)
                    && (!prefs().getBoolean("lyrics_wifi_only", false) || onWifi())) {
                LyricsStore.markTried(this, s);
                LyricsStore.Lyrics fetched = LyricsStore.fetchOnline(this, s);
                if (fetched != null && !fetched.lines.isEmpty()) {
                    l = fetched;
                    maybeExportLyricsTxt(s, fetched);
                }
            }
            final LyricsStore.Lyrics fl = l;
            runOnUiThread(() -> {
                if (!bound || svc == null || svc.current() != s) return;
                inlineLyrics = fl;
                updateNpLyric(svc != null ? svc.position() : 0);
                if (fl == null || fl.lines.isEmpty()) {
                    setInlineHint("مفيش كلمات لسه — اضغط هنا لإضافة أو تحميل الكلمات");
                } else if (!fl.synced) {
                    setInlineHint("الكلمات متاحة — اضغط لعرضها");
                }
            });
        }).start();
    }

    private void maybeExportLyricsTxt(Song s, LyricsStore.Lyrics l) {
        if (!prefs().getBoolean("lyrics_txt_export", true)) return;
        LyricsExporter.export(this, s, l);
    }

    private void setInlineHint(String hint) {
        TextView h = findViewById(R.id.lyr_hint);
        if (h == null) return;
        setInlineLines("", "", "", "", "");
        if (hint == null || hint.isEmpty()) {
            h.setVisibility(View.GONE);
        } else {
            h.setText(hint);
            h.setVisibility(View.VISIBLE);
        }
    }

    private void setInlineLines(String p2, String prev, String cur, String next, String n2) {
        TextView h = findViewById(R.id.lyr_hint);
        if (h != null) h.setVisibility(View.GONE);
        ((TextView) findViewById(R.id.lyr_p2)).setText(p2);
        ((TextView) findViewById(R.id.lyr_prev)).setText(prev);
        ((TextView) findViewById(R.id.lyr_cur)).setText(cur);
        ((TextView) findViewById(R.id.lyr_next)).setText(next);
        ((TextView) findViewById(R.id.lyr_n2)).setText(n2);
    }

    private String lineAt(int i) {
        return (inlineLyrics != null && i >= 0 && i < inlineLyrics.lines.size()) ? inlineLyrics.lines.get(i) : "";
    }

    private void updateInlineLyrics(long posMs) {
        if (inlineLyrics == null || !inlineLyrics.synced) return;
        int idx = LyricsStore.activeLine(inlineLyrics, posMs);
        if (idx < 0) { setInlineLines("", "", "...", "", ""); return; }
        String cur = lineAt(idx);
        TextView curTv = findViewById(R.id.lyr_cur);
        if (!cur.equals(curTv.getText().toString()))
            setInlineLines(lineAt(idx - 2), lineAt(idx - 1), cur, lineAt(idx + 1), lineAt(idx + 2));
        curTv.setTextColor(prefs().getInt("lyrics_highlight", 0xFFB9A6FF));
    }

    // ---------- lyrics page ----------
    private void setupLyricsPage() {
        findViewById(R.id.btn_fetch_lyrics).setOnClickListener(v -> fetchLyricsOnline());
        findViewById(R.id.btn_add_lyrics).setOnClickListener(v -> showAddLyricsDialog());
        findViewById(R.id.btn_lyrics_color).setOnClickListener(v -> showColorPicker("lyrics_color", "لون الكلمات", () -> renderLyrics()));
        findViewById(R.id.btn_translate).setOnClickListener(v -> onTranslateClicked());
    }

    private void onTranslateClicked() {
        if (lyrics == null || lyrics.lines.isEmpty()) {
            Toast.makeText(this, "حمّل أو اكتب الكلمات الأول", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean showing = prefs().getBoolean("show_translation", true);
        if (translations != null || LyricsTranslator.isCached(this, svc.current())) {
            prefs().edit().putBoolean("show_translation", !showing).apply();
            renderLyrics();
            return;
        }
        Song s = svc.current();
        TextView status = findViewById(R.id.lyrics_status);
        status.setText("بيترجم الكلمات للعربي...");
        new Thread(() -> {
            List<String> tr = LyricsTranslator.translate(this, s, lyrics.lines);
            runOnUiThread(() -> {
                if (tr == null) {
                    status.setText("الترجمة فشلت (مشكلة نت أو ضغط على خدمة الترجمة المجانية). جرّب تاني.");
                } else {
                    translations = tr;
                    prefs().edit().putBoolean("show_translation", true).apply();
                    status.setText("الترجمة: ترجمة آلية (جوجل) — ممكن أخطاء في المعنى.");
                    renderLyrics();
                }
            });
        }).start();
    }

    private void loadLyricsForCurrent() {
        if (!bound || svc == null || svc.current() == null) return;
        Song s = svc.current();
        TextView status = findViewById(R.id.lyrics_status);
        status.setText("بيحمّل الكلمات...");
        new Thread(() -> {
            LyricsStore.Lyrics l = LyricsStore.loadLocal(this, s);
            runOnUiThread(() -> {
                lyrics = l;
                lyricsActiveIdx = -2;
                if (l == null) {
                    status.setText("مفيش كلمات محفوظة. جرّب «بحث أونلاين» أو «إضافة كلمات».");
                    renderLyrics();
                } else {
                    status.setText("المصدر: " + l.source + (l.synced ? " (متزامنة مع الصوت)" : " (نص عادي)"));
                    renderLyrics();
                }
            });
        }).start();
    }

    private void fetchLyricsOnline() {
        if (!bound || svc == null || svc.current() == null) return;
        Song s = svc.current();
        TextView status = findViewById(R.id.lyrics_status);
        status.setText("بيدوّر على الكلمات أونلاين...");
        new Thread(() -> {
            LyricsStore.Lyrics l = LyricsStore.fetchOnline(this, s);
            runOnUiThread(() -> {
                if (l == null || l.lines.isEmpty()) {
                    status.setText("ملقناش كلمات للأغنية دي أونلاين. ممكن تضيفها بنفسك من «إضافة كلمات».");
                } else {
                    lyrics = l;
                    translations = null;
                    lyricsActiveIdx = -2;
                    status.setText("المصدر: " + l.source + (l.synced ? " (متزامنة مع الصوت)" : " (نص عادي)"));
                    maybeExportLyricsTxt(s, l);
                    renderLyrics();
                    loadInlineLyrics();
                }
            });
        }).start();
    }

    private void renderLyrics() {
        LinearLayout box = findViewById(R.id.lyrics_container);
        box.removeAllViews();
        lyricViews.clear();
        lyricTransViews.clear();
        int color = prefs().getInt("lyrics_color", 0xFFFFFFFF);
        if (lyrics == null || lyrics.lines.isEmpty()) {
            TextView tv = new TextView(this);
            tv.setText("مفيش كلمات لسه.");
            tv.setTextColor(color);
            tv.setTextSize(16);
            tv.setGravity(android.view.Gravity.CENTER);
            box.addView(tv);
            return;
        }
        boolean showTr = prefs().getBoolean("show_translation", true);
        if (showTr && translations == null && svc != null && svc.current() != null) {
            translations = LyricsTranslator.loadCached(this, svc.current(), lyrics.lines.size());
        }
        for (int i = 0; i < lyrics.lines.size(); i++) {
            String line = lyrics.lines.get(i);
            TextView tv = new TextView(this);
            tv.setText(line.isEmpty() ? "•" : line);
            tv.setTextColor(color);
            tv.setTextSize(18);
            tv.setGravity(android.view.Gravity.CENTER);
            tv.setPadding(0, 10, 0, 2);
            box.addView(tv);
            lyricViews.add(tv);
            TextView trv = null;
            if (showTr && translations != null && i < translations.size() && !translations.get(i).isEmpty()) {
                trv = new TextView(this);
                trv.setText(translations.get(i));
                trv.setTextColor(0xFF8EC9FF);
                trv.setTextSize(14);
                trv.setGravity(android.view.Gravity.CENTER);
                trv.setPadding(0, 0, 0, 10);
                box.addView(trv);
            } else {
                tv.setPadding(0, 10, 0, 10);
            }
            lyricTransViews.add(trv);
        }
        lyricsActiveIdx = -2;
    }

    private void updateLyricsHighlight(long posMs) {
        int idx = LyricsStore.activeLine(lyrics, posMs);
        if (idx == lyricsActiveIdx) return;
        int base = prefs().getInt("lyrics_color", 0xFFFFFFFF);
        int highlight = prefs().getInt("lyrics_highlight", 0xFFB9A6FF);
        for (int i = 0; i < lyricViews.size(); i++) {
            TextView tv = lyricViews.get(i);
            TextView trv = i < lyricTransViews.size() ? lyricTransViews.get(i) : null;
            if (i == idx) {
                tv.setTextColor(highlight);
                tv.setTextSize(22);
                tv.setTypeface(null, android.graphics.Typeface.BOLD);
                if (trv != null) { trv.setTextSize(16); trv.setTypeface(null, android.graphics.Typeface.BOLD); }
            } else {
                tv.setTextColor(base);
                tv.setTextSize(18);
                tv.setTypeface(null, android.graphics.Typeface.NORMAL);
                if (trv != null) { trv.setTextSize(14); trv.setTypeface(null, android.graphics.Typeface.NORMAL); }
            }
        }
        lyricsActiveIdx = idx;
        if (idx >= 0) {
            ScrollView sc = findViewById(R.id.lyrics_scroll);
            TextView tv = lyricViews.get(idx);
            sc.smoothScrollTo(0, Math.max(0, tv.getTop() - sc.getHeight() / 3));
        }
    }

    private void showAddLyricsDialog() {
        if (!bound || svc == null || svc.current() == null) return;
        EditText et = new EditText(this);
        et.setHint("الصق الكلمات هنا. لو عندك كلمات بصيغة LRC (بأوقات [د:ث]) الصقها وهتتحرك مع الصوت.");
        et.setMinLines(8);
        et.setGravity(android.view.Gravity.TOP | android.view.Gravity.RIGHT);
        new AlertDialog.Builder(this)
                .setTitle("إضافة كلمات")
                .setView(et)
                .setPositiveButton("حفظ", (d, w) -> {
                    String t = et.getText().toString().trim();
                    if (t.isEmpty()) return;
                    LyricsTranslator.clear(this, svc.current());
                    translations = null;
                    LyricsStore.saveManual(this, svc.current(), t);
                    LyricsStore.Lyrics saved = LyricsStore.loadLocal(this, svc.current());
                    if (saved != null) maybeExportLyricsTxt(svc.current(), saved);
                    Toast.makeText(this, "اتحفظت", Toast.LENGTH_SHORT).show();
                    loadLyricsForCurrent();
                    loadInlineLyrics();
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    // ---------- settings ----------

    // ======================= settings screen (2.24+) =======================
    private View settingsPage;
    private int stCard, stText, stDim, stAccent, stBg;
    private boolean stDark;

    private boolean settingsOpen() {
        return settingsPage != null && settingsPage.getParent() != null;
    }

    private void openSettings() {
        ViewGroup content = (ViewGroup) findViewById(android.R.id.content);
        if (content == null || content.getChildCount() == 0) return;
        ViewGroup root = (ViewGroup) content.getChildAt(0);
        if (settingsPage != null && settingsPage.getParent() != null)
            ((ViewGroup) settingsPage.getParent()).removeView(settingsPage);
        settingsPage = buildSettingsPage();
        root.addView(settingsPage, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    }

    private void closeSettings() {
        if (settingsPage != null && settingsPage.getParent() != null)
            ((ViewGroup) settingsPage.getParent()).removeView(settingsPage);
        settingsPage = null;
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private View buildSettingsPage() {
        stDark = !"light".equals(prefs().getString("app_theme", "dark"));
        stBg = stDark ? 0xFF0F0D17 : 0xFFF7F4FC;
        stCard = stDark ? 0xFF1C1929 : 0xFFFFFFFF;
        stText = stDark ? 0xFFFFFFFF : 0xFF1B1826;
        stDim = stDark ? 0xFF9C97B0 : 0xFF6B6580;
        stAccent = stDark ? 0xFFB39DDB : 0xFF6A3DE8;

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(stBg);
        sv.setFillViewport(true);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(12), dp(14), dp(30));
        sv.addView(box);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, 0, 0, dp(10));
        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(30f);
        back.setTextColor(stText);
        back.setPadding(dp(6), 0, dp(14), 0);
        back.setOnClickListener(v -> closeSettings());
        head.addView(back);
        LinearLayout ht = new LinearLayout(this);
        ht.setOrientation(LinearLayout.VERTICAL);
        TextView h1 = new TextView(this);
        h1.setText("الإعدادات");
        h1.setTextSize(23f);
        h1.setTextColor(stText);
        h1.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        ht.addView(h1);
        String vn = "";
        try { vn = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Throwable ignored) {}
        TextView h2 = new TextView(this);
        h2.setText("نغم " + vn);
        h2.setTextSize(12f);
        h2.setTextColor(stDim);
        ht.addView(h2);
        head.addView(ht, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(head);

        // ---------- playback ----------
        stSection(box, "التشغيل");
        LinearLayout c1 = stCardBox();
        stSwitch(c1, "تذكّر آخر موضع في كل أغنية", "لما ترجع للأغنية تكمّل من نفس المكان", "remember_position", true);
        stNumber(c1, "المدة اللي تتحسب «اتشغلت»", "الأغنية متتحسبش في الأكثر تشغيلًا قبل المدة دي", "min_play_secs", 20, 0, 180, "ثانية");
        stChoice(c1, "إغلاق التطبيق تلقائيًا لو مفيش تشغيل",
                "بيقفل التشغيل والإشعار بعد المدة دي من الوقوف",
                "auto_close_idle", "0",
                new String[]{"0", "5", "15", "30"},
                new String[]{"مفيش", "بعد 5 دقايق", "بعد 15 دقيقة", "بعد 30 دقيقة"});
        stSwitch(c1, "شغّل الخلط في أي قائمة تبدأها", "أول ما تشغّل قائمة، الخلط بيتفعّل لوحده", "shuffle_all", false);
        stSwitch(c1, "خلط عشوائي", "كل أغنية تختار اللي بعدها بشكل عشوائي مش ترتيب ثابت", "random_shuffle", false);
        stSwitch(c1, "لو نفس القائمة اشتغلت تاني: ابدأها من الأول", "لو قافل الخيار، هتكمّل من مكانها", "replace_same_queue", true);
        stSwitch(c1, "اسمح لتطبيقات وأجهزة تانية تتحكم", "تتحكم في التكرار والخلط والمفضلة من بره نغم", "external_control", false);
        stSwitch(c1, "اقفل التطبيق لما يتشال من التطبيقات المفتوحة",
                "لو سحبت نغم من قائمة التطبيقات، التشغيل يقف", "stop_on_swipe_away", false);
        stNote(c1, "الفتح على آخر أغنية", "نغم بيفتح على آخر أغنية واقف، ومش بيشغّل لوحده — انت اللي بتدوس تشغيل");
        stNote(c1, "التشغيل في الخلفية", "شغّال دايمًا في نغم: الإشعار بيفضل موجود والتشغيل بيكمل بره التطبيق");
        box.addView(c1);

        // ---------- buttons ----------
        stSection(box, "الأزرار والرجوع");
        LinearLayout c2 = stCardBox();
        stChoice(c2, "زر الأغنية السابقة",
                null, "prev_behavior", "prev",
                new String[]{"prev", "restart", "restart_then_prev"},
                new String[]{"يروح للأغنية السابقة", "يعيد الأغنية من الأول", "يعيد من الأول، ولو دست تاني يروح للسابقة"});
        stChoice(c2, "زر الرجوع",
                null, "back_behavior", "back",
                new String[]{"back", "exit", "minimize"},
                new String[]{"يرجع للشاشة اللي قبلها", "يقفل التطبيق", "يصغّر التطبيق"});
        stSwitch(c2, "تأكيد قبل الخروج", "يسألك قبل ما يقفل", "confirm_exit", false);
        stSwitch(c2, "«التالي» و«السابق» يعملوا تقديم وترجيع", "بدل ما يغيّروا الأغنية", "nextprev_ffrw", false);
        stChoice(c2, "مقدار التقديم والترجيع", null, "ffrw_secs", "30",
                new String[]{"10", "30", "60"}, new String[]{"10 ثواني", "30 ثانية", "دقيقة"});
        box.addView(c2);

        // ---------- library ----------
        stSection(box, "المكتبة والوسوم");
        LinearLayout c3 = stCardBox();
        stSwitch(c3, "افحص المكتبة تلقائيًا", "لما ملفات الصوت على الموبايل تتغير", "auto_scan", true);
        stChoice(c3, "طريقة دمج الألبومات",
                "إزاي نعتبر الأغاني من نفس الألبوم",
                "album_merge", "name_aa",
                new String[]{"name", "name_aa", "name_aa_comp_year"},
                new String[]{"بالاسم بس", "بالاسم + فنان الألبوم", "بالاسم + فنان الألبوم + الملحن + السنة"});
        stSwitch(c3, "استخدم folder.jpg و cover.jpg و AlbumArt.jpg",
                "لو مفيش صورة جوّه الملف نفسه", "folder_art", true);
        stChoice(c3, "مصدر الكلمات المفضل", "لما يكون في أكتر من مصدر", "lyrics_source", "auto",
                new String[]{"auto", "local", "online"},
                new String[]{"ملف .lrc الأول وبعدين الإنترنت", "ملف .lrc بس", "الإنترنت بس"});
        stSwitch(c3, "إخفاء الحقول الإضافية", "يشيل الألبوم والملحن والسنة من معلومات الأغنية", "hide_extra_tags", false);
        stSwitch(c3, "إظهار أسماء الملفات بدل العناوين", "في كل القوايم وشاشة التشغيل", "show_filenames", false);
        box.addView(c3);

        // ---------- display ----------
        stSection(box, "العرض");
        LinearLayout c4 = stCardBox();
        stSwitch(c4, "إظهار أغلفة الألبومات", "في القوايم وشاشة التشغيل", "show_album_art", true);
        stAction(c4, "الشكل والإشعارات والكلمات", "الثيم، ألوان الإشعار، شكل الغلاف، بحث الكلمات", this::showSettings);
        box.addView(c4);

        // ---------- headphones ----------
        stSection(box, "السماعات والبلوتوث");
        LinearLayout c5 = stCardBox();
        stSwitch(c5, "وقّف مؤقتًا لما السماعات أو البلوتوث يفصل", null, "pause_on_disconnect", true);
        stSwitch(c5, "كمّل لما ترجع توصل تاني", null, "resume_on_connect", true);
        stSwitch(c5, "بس لو الإيقاف كان بسبب الفصل", "مش هيكمّل لو انت اللي وقفت بنفسك", "exception_own_pause", true);
        stSwitch(c5, "امنع التشغيل التلقائي غير المرغوب", "ميشغّلش لوحده لما جهاز يتوصل", "block_autoplay", true);
        stChoice(c5, "ضغطتين على زر السماعة", null, "headset_double", "next",
                new String[]{"next", "prev", "ff", "none"},
                new String[]{"الأغنية التالية", "الأغنية السابقة", "تقديم", "مفيش"});
        stChoice(c5, "3 ضغطات على زر السماعة", null, "headset_triple", "prev",
                new String[]{"next", "prev", "ff", "none"},
                new String[]{"الأغنية التالية", "الأغنية السابقة", "تقديم", "مفيش"});
        stNote(c5, "4 ضغطات أو أكتر", "تقديم سريع — بيتظبط مع مقدار التقديم اللي فوق");
        box.addView(c5);

        // ---------- menus ----------
        stSection(box, "القوائم والخيارات");
        LinearLayout c6 = stCardBox();
        stAction(c6, "خيارات المجلد", "اختار اللي يظهر لما تدوس مطولًا على مجلد", this::showFolderMenuPrefs);
        stAction(c6, "خيارات الأغنية", "اختار اللي يظهر لما تدوس مطولًا على أغنية", this::showSongMenuPrefs);
        if (Build.VERSION.SDK_INT >= 23 && !android.provider.Settings.System.canWrite(this)) {
            stAction(c6, "اسمح بتغيير نغمة الرنين", "أندرويد بيطلب إذن مرة واحدة", () -> {
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS,
                            android.net.Uri.parse("package:" + getPackageName())));
                } catch (Throwable t) {
                    Toast.makeText(this, "افتح إعدادات الجهاز واسمح بتعديل إعدادات النظام", Toast.LENGTH_LONG).show();
                }
            });
        }
        box.addView(c6);

        // ---------- about ----------
        stSection(box, "عن التطبيق");
        LinearLayout c7 = stCardBox();
        stAction(c7, "تصدير نسخة كاملة",
                "ملف واحد فيه التطبيق وإعداداتك وقوايمك ومفضلتك وسجل التشغيل", this::confirmFullExport);
        stAction(c7, "تحقق من التحديثات", "بيسأل GitHub لو فيه إصدار أحدث", this::manualUpdateCheck);
        stAction(c7, "عن نغم", "الإصدار والتصميم والحقوق", this::showAbout);
        box.addView(c7);

        return sv;
    }

    private void stSection(LinearLayout box, String title) {
        TextView h = new TextView(this);
        h.setText(title);
        h.setTextSize(13f);
        h.setTextColor(stAccent);
        h.setPadding(dp(10), dp(20), dp(10), dp(8));
        box.addView(h);
    }

    private LinearLayout stCardBox() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(rounded(stCard, 22));
        l.setPadding(dp(16), dp(4), dp(16), dp(4));
        return l;
    }

    private LinearLayout stRow(String title, String summary) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(12));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(15.5f);
        t.setTextColor(stText);
        texts.addView(t);
        if (summary != null && !summary.isEmpty()) {
            TextView s = new TextView(this);
            s.setText(summary);
            s.setTextSize(12f);
            s.setTextColor(stDim);
            s.setPadding(0, dp(3), 0, 0);
            texts.addView(s);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    private void stSwitch(LinearLayout card, String title, String summary, String key, boolean def) {
        LinearLayout row = stRow(title, summary);
        android.widget.Switch sw = new android.widget.Switch(this);
        sw.setChecked(prefs().getBoolean(key, def));
        sw.setOnCheckedChangeListener((b, on) -> {
            prefs().edit().putBoolean(key, on).apply();
            onSettingChanged(key);
        });
        row.addView(sw);
        card.addView(row);
    }

    private void stChoice(LinearLayout card, String title, String summary, String key, String def,
                          String[] values, String[] labels) {
        String cur = prefs().getString(key, def);
        int idx = 0;
        for (int i = 0; i < values.length; i++) if (values[i].equals(cur)) idx = i;
        final int curIdx = idx;
        LinearLayout row = stRow(title, summary);
        TextView val = new TextView(this);
        val.setText(labels[idx]);
        val.setTextSize(12.5f);
        val.setTextColor(stAccent);
        val.setPadding(dp(10), 0, dp(2), 0);
        row.addView(val);
        row.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle(title)
                .setSingleChoiceItems(labels, curIdx, (d, w) -> {
                    prefs().edit().putString(key, values[w]).apply();
                    d.dismiss();
                    onSettingChanged(key);
                    openSettings();
                })
                .setNegativeButton("إلغاء", null)
                .show());
        card.addView(row);
    }

    private void stNumber(LinearLayout card, String title, String summary, String key, int def, int min, int max, String suffix) {
        LinearLayout row = stRow(title, summary);
        TextView val = new TextView(this);
        val.setText(prefs().getInt(key, def) + " " + suffix);
        val.setTextSize(12.5f);
        val.setTextColor(stAccent);
        row.addView(val);
        row.setOnClickListener(v -> {
            final EditText in = new EditText(this);
            in.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            in.setText(String.valueOf(prefs().getInt(key, def)));
            new AlertDialog.Builder(this)
                    .setTitle(title)
                    .setView(in)
                    .setPositiveButton("حفظ", (d, w) -> {
                        int n = def;
                        try { n = Integer.parseInt(in.getText().toString().trim()); } catch (Throwable ignored) {}
                        if (n < min) n = min;
                        if (n > max) n = max;
                        prefs().edit().putInt(key, n).apply();
                        openSettings();
                    })
                    .setNegativeButton("إلغاء", null)
                    .show();
        });
        card.addView(row);
    }

    private void stAction(LinearLayout card, String title, String summary, Runnable r) {
        LinearLayout row = stRow(title, summary);
        TextView chev = new TextView(this);
        chev.setText("›");
        chev.setTextSize(22f);
        chev.setTextColor(stDim);
        chev.setPadding(dp(8), 0, 0, 0);
        row.addView(chev);
        row.setOnClickListener(v -> r.run());
        card.addView(row);
    }

    private void stNote(LinearLayout card, String title, String summary) {
        LinearLayout row = stRow(title, summary);
        TextView tag = new TextView(this);
        tag.setText("ثابت");
        tag.setTextSize(11f);
        tag.setTextColor(stDim);
        row.addView(tag);
        card.addView(row);
    }

    /** live side effects when a setting changes */
    private void onSettingChanged(String key) {
        if ("album_merge".equals(key) || "show_filenames".equals(key) || "show_album_art".equals(key)) {
            refreshRows();
        } else if ("external_control".equals(key)) {
            if (svc != null) svc.refreshSessionState();
        } else if ("auto_scan".equals(key)) {
            if (prefs().getBoolean("auto_scan", true)) registerMediaObserver();
            else unregisterMediaObserver();
        }
    }

    private void showFolderMenuPrefs() {
        showMenuPrefs("folder_menu", FolderMenuSpec.keys(), FolderMenuSpec.labels());
    }

    private void showSongMenuPrefs() {
        showMenuPrefs("song_menu", SongMenuSpec.keys(), SongMenuSpec.labels());
    }

    private void showMenuPrefs(String key, String[] keys, String[] labels) {
        Set<String> cur = prefs().getStringSet(key, null);
        boolean folder = "folder_menu".equals(key);
        List<String> k2 = new ArrayList<>();
        List<String> l2 = new ArrayList<>();
        for (int i = 0; i < keys.length; i++) {
            if (folder ? !FolderMenuSupport.isSupported(keys[i]) : !SongMenuSupport.isSupported(keys[i])) continue;
            k2.add(keys[i]);
            l2.add(labels[i]);
        }
        final String[] fk = k2.toArray(new String[0]);
        final String[] fl = l2.toArray(new String[0]);
        final boolean[] on = new boolean[fk.length];
        for (int i = 0; i < fk.length; i++) on[i] = cur == null || cur.contains(fk[i]);
        new AlertDialog.Builder(this)
                .setTitle("خيارات " + ("folder_menu".equals(key) ? "المجلد" : "الأغنية"))
                .setMultiChoiceItems(fl, on, (d, w, checked) -> on[w] = checked)
                .setPositiveButton("حفظ", (d, w) -> {
                    java.util.HashSet<String> set = new java.util.HashSet<>();
                    for (int i = 0; i < fk.length; i++) if (on[i]) set.add(fk[i]);
                    prefs().edit().putStringSet(key, set).apply();
                    Toast.makeText(this, "اتحفظ", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void showSettings() {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 24, 40, 24);
        sv.addView(box);

        SharedPreferences p = prefs();

        TextView ver = new TextView(this);
        String vn = "";
        try { vn = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Throwable ignored) {}
        ver.setText("نغم " + vn);
        ver.setTextSize(12f);
        ver.setTextColor(0xFF8A8AA0);
        ver.setPadding(0, 0, 0, dp(10));
        box.addView(ver);

        Button folders = new Button(this);
        folders.setText("مجلدات الأغاني (تصفّح التليفون واختار)");
        folders.setOnClickListener(v -> openFolderPicker());
        box.addView(folders);

        box.addView(radioGroup(this, "شكل الإشعار على شاشة القفل",
                new String[]{"system", "custom"}, new String[]{"النظام (أندرويد)", "مخصص (ألوان نغم)"},
                p.getString("notif_style", "system"), v -> { p.edit().putString("notif_style", v).apply(); refreshNotif(); }));

        box.addView(radioGroup(this, "خلفية الإشعار المخصص",
                new String[]{"dark", "light"}, new String[]{"داكن", "فاتح (وايت)"},
                p.getString("notif_bg", "dark"), v -> { p.edit().putString("notif_bg", v).apply(); refreshNotif(); }));

        box.addView(radioGroup(this, "حجم الإشعار المخصص",
                new String[]{"small", "big"}, new String[]{"صغير", "كبير (بصورة الألبوم)"},
                p.getString("notif_size", "big"), v -> { p.edit().putString("notif_size", v).apply(); refreshNotif(); }));

        Button notifColor = new Button(this);
        notifColor.setText("لون عنوان الأغنية في الإشعار");
        notifColor.setOnClickListener(v -> showColorPicker("notif_accent", "لون الإشعار", this::refreshNotif));
        box.addView(notifColor);

        Button lyrColor = new Button(this);
        lyrColor.setText("لون الكلمات");
        lyrColor.setOnClickListener(v -> showColorPicker("lyrics_color", "لون الكلمات", this::renderLyrics));
        box.addView(lyrColor);

        Button lyrHigh = new Button(this);
        lyrHigh.setText("لون السطر الشغال في الكلمات");
        lyrHigh.setOnClickListener(v -> showColorPicker("lyrics_highlight", "لون السطر الحالي", this::renderLyrics));
        box.addView(lyrHigh);

        box.addView(radioGroup(this, "شكل التطبيق",
                new String[]{"dark", "amoled", "light"}, new String[]{"داكن", "أسود AMOLED", "فاتح (وايت)"},
                p.getString("app_theme", "dark"), v -> { p.edit().putString("app_theme", v).apply(); applyAppTheme(); }));

        android.widget.CheckBox wifiOnly = new android.widget.CheckBox(this);
        wifiOnly.setText("تحميل الكلمات على Wi-Fi بس");
        wifiOnly.setChecked(p.getBoolean("lyrics_wifi_only", false));
        wifiOnly.setOnCheckedChangeListener((cb, on) -> p.edit().putBoolean("lyrics_wifi_only", on).apply());
        box.addView(wifiOnly);

        android.widget.CheckBox autoLy = new android.widget.CheckBox(this);
        autoLy.setText("حمّل الكلمات تلقائيًا أول مرة تشغّل الأغنية");
        autoLy.setChecked(p.getBoolean("auto_lyrics", true));
        autoLy.setOnCheckedChangeListener((cb, on) -> p.edit().putBoolean("auto_lyrics", on).apply());
        box.addView(autoLy);

        android.widget.CheckBox txtEx = new android.widget.CheckBox(this);
        txtEx.setText("احفظ نسخة TXT من الكلمات في " + LyricsExporter.FOLDER_LABEL);
        txtEx.setChecked(p.getBoolean("lyrics_txt_export", true));
        txtEx.setOnCheckedChangeListener((cb, on) -> p.edit().putBoolean("lyrics_txt_export", on).apply());
        box.addView(txtEx);

        Button bulkAll = new Button(this);
        bulkAll.setText("بحث عن كلمات كل الأغاني");
        bulkAll.setOnClickListener(v -> showBulkDialog(false));
        box.addView(bulkAll);

        Button bulkNew = new Button(this);
        bulkNew.setText("بحث عن كلمات الأغاني الجديدة بس");
        bulkNew.setOnClickListener(v -> showBulkDialog(true));
        box.addView(bulkNew);

        box.addView(radioGroup(this, "الغلاف",
                new String[]{"rotate", "static"},
                new String[]{"بيلف (فينيل)", "ثابت"},
                p.getBoolean("art_spin", true) ? "rotate" : "static",
                v -> { p.edit().putBoolean("art_spin", "rotate".equals(v)).apply(); applyArtStyle(); }));

        box.addView(radioGroup(this, "الحركة حوالين الغلاف",
                new String[]{"waves", "bars", "rings", "dots", "none"},
                new String[]{"موجات", "أعمدة", "حلقات", "نقط بتلف", "مفيش"},
                p.getString("art_motion", ArtView.MOTION_WAVES),
                v -> { p.edit().putString("art_motion", v).apply(); applyArtStyle(); }));

        android.widget.CheckBox keepPlay = new android.widget.CheckBox(this);
        keepPlay.setText("لو دست X على شاشة القفل، الموسيقى تفضل شغالة");
        keepPlay.setChecked(p.getBoolean("keep_on_dismiss", true));
        keepPlay.setOnCheckedChangeListener((cb, on) -> p.edit().putBoolean("keep_on_dismiss", on).apply());
        box.addView(keepPlay);

        android.widget.CheckBox lockPl = new android.widget.CheckBox(this);
        lockPl.setText("شاشة قفل نغم فوق قفل الجهاز (اختياري)");
        lockPl.setChecked(p.getBoolean("lock_player", false));
        lockPl.setOnCheckedChangeListener((cb, on) -> p.edit().putBoolean("lock_player", on).apply());
        box.addView(lockPl);

        Button lockPreview = new Button(this);
        lockPreview.setText("معاينة شاشة قفل نغم");
        lockPreview.setOnClickListener(v -> {
            if (svc != null && svc.current() != null) {
                startActivity(new Intent(this, LockPlayerActivity.class));
            } else {
                Toast.makeText(this, "شغّل أغنية الأول", Toast.LENGTH_SHORT).show();
            }
        });
        box.addView(lockPreview);

        if (Build.VERSION.SDK_INT >= 23 && !android.provider.Settings.canDrawOverlays(this)) {
            Button overlay = new Button(this);
            overlay.setText("اسمح لنغم بالعرض فوق التطبيقات (عشان شاشة القفل تظهر لوحدها)");
            overlay.setOnClickListener(v -> {
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            android.net.Uri.parse("package:" + getPackageName())));
                } catch (Throwable t) {
                    Toast.makeText(this, "افتح إعدادات الجهاز واسمح بالعرض فوق التطبيقات", Toast.LENGTH_LONG).show();
                }
            });
            box.addView(overlay);
        }

        new AlertDialog.Builder(this).setTitle("الإعدادات").setView(sv).setPositiveButton("تم", null).show();
    }

    // ---------- bulk lyrics fetch ----------
    private volatile boolean bulkCancel = false;
    private boolean bulkRunning = false;

    private boolean onWifi() {
        android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        if (Build.VERSION.SDK_INT >= 23) {
            android.net.Network n = cm.getActiveNetwork();
            if (n == null) return false;
            android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(n);
            return nc != null && nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI);
        }
        android.net.NetworkInfo ni = cm.getActiveNetworkInfo();
        return ni != null && ni.getType() == android.net.ConnectivityManager.TYPE_WIFI;
    }

    private void showBulkDialog(boolean onlyNew) {
        if (bulkRunning) { Toast.makeText(this, "في بحث شغال بالفعل", Toast.LENGTH_SHORT).show(); return; }
        if (songs.isEmpty()) { Toast.makeText(this, "مفيش أغاني في المكتبة", Toast.LENGTH_SHORT).show(); return; }
        if (prefs().getBoolean("lyrics_wifi_only", false) && !onWifi()) {
            Toast.makeText(this, "إعداد «Wi-Fi بس» شغال ومش على Wi-Fi دلوقتي", Toast.LENGTH_LONG).show();
            return;
        }
        TextView tv = new TextView(this);
        tv.setPadding(40, 30, 40, 30);
        tv.setTextSize(15);
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(onlyNew ? "كلمات الأغاني الجديدة" : "كلمات كل الأغاني")
                .setView(tv)
                .setNegativeButton("إيقاف", (d, w) -> bulkCancel = true)
                .setCancelable(false)
                .create();
        dlg.show();

        bulkCancel = false;
        bulkRunning = true;
        List<Song> lib = new ArrayList<>(songs);
        new Thread(() -> {
            int found = 0, missing = 0, skipped = 0, done = 0;
            for (Song s : lib) {
                if (bulkCancel) break;
                done++;
                int d = done, total = lib.size();
                runOnUiThread(() -> tv.setText(d + "/" + total + " — " + s.title));
                if (LyricsStore.hasStored(this, s)) { skipped++; continue; }
                if (onlyNew && LyricsStore.isTried(this, s)) { skipped++; continue; }
                LyricsStore.Lyrics l = LyricsStore.fetchOnline(this, s);
                LyricsStore.markTried(this, s);
                if (l != null && !l.lines.isEmpty()) { found++; maybeExportLyricsTxt(s, l); } else missing++;
                try { Thread.sleep(700); } catch (InterruptedException ignored) {} // احترام حدود الخدمة
                if (bound && svc != null && svc.current() == s && l != null) {
                    runOnUiThread(this::loadInlineLyrics);
                }
            }
            int fFound = found, fMissing = missing, fSkipped = skipped;
            boolean cancelled = bulkCancel;
            runOnUiThread(() -> {
                bulkRunning = false;
                tv.setText((cancelled ? "اتوقف بدري.\n\n" : "خلص!\n\n")
                        + "اتلقت كلمات: " + fFound + " أغنية\n"
                        + "مفيش كلمات ليها أونلاين: " + fMissing + "\n"
                        + "اتخطت (موجودة/اتجربت قبل كده): " + fSkipped);
                dlg.setTitle("النتيجة");
            });
        }).start();
    }

    // ---------- -5s/+5s skip buttons (tap once or hold to repeat) ----------
    private void skipBy(int deltaMs) {
        if (!bound || svc == null || svc.current() == null) return;
        int p = svc.position() + deltaMs;
        int d = svc.duration();
        if (p < 0) p = 0;
        if (d > 0 && p > d) p = d;
        svc.seekTo(p);
    }

    // tapping the artist name / the playlists line on the now-playing screen
    private void setupPlayerLinks() {
        findViewById(R.id.btn_add_pl).setOnClickListener(v -> {
            if (bound && svc != null && svc.current() != null) buildAddToPlaylistDialog(svc.current());
            else Toast.makeText(this, "مفيش أغنية شغالة", Toast.LENGTH_SHORT).show();
        });
        findViewById(R.id.btn_song_options).setOnClickListener(v -> {
            if (bound && svc != null && svc.current() != null) showSongOptions(svc.current());
            else Toast.makeText(this, "مفيش أغنية شغالة", Toast.LENGTH_SHORT).show();
        });
        View artView = findViewById(R.id.art);
        artView.setOnLongClickListener(v -> {
            if (bound && svc != null && svc.current() != null) { showSongOptions(svc.current()); return true; }
            return false;
        });
        View mini = findViewById(R.id.mini_player);
        mini.setOnLongClickListener(v -> {
            if (bound && svc != null && svc.current() != null) { showSongOptions(svc.current()); return true; }
            return false;
        });
        findViewById(R.id.btn_down).setOnClickListener(v -> ((ViewFlipper) findViewById(R.id.flipper)).setDisplayedChild(0));
        findViewById(R.id.btn_lyrics).setOnClickListener(v -> {
            ((ViewFlipper) findViewById(R.id.flipper)).setDisplayedChild(2);
            loadLyricsForCurrent();
        });
        findViewById(R.id.btn_queue).setOnClickListener(v -> {
            ((ViewFlipper) findViewById(R.id.flipper)).setDisplayedChild(0);
            mode = M_QUEUE;
            refreshRows();
        });
        findViewById(R.id.np_artist).setOnClickListener(v -> {
            if (bound && svc != null && svc.current() != null) openArtist(svc.current().displayArtist());
        });
        findViewById(R.id.np_playlists).setOnClickListener(v -> {
            if (!bound || svc == null || svc.current() == null) return;
            final List<String> names = LibraryStore.playlistsContaining(this, svc.current().contentUri);
            if (names.isEmpty()) {
                Toast.makeText(this, "الأغنية دي مش في أي قائمة", Toast.LENGTH_SHORT).show();
                return;
            }
            if (names.size() == 1) {
                openPlaylistByName(names.get(0));
                return;
            }
            new AlertDialog.Builder(this).setTitle("افتح قائمة")
                    .setItems(names.toArray(new String[0]), (d, w) -> openPlaylistByName(names.get(w)))
                    .setNegativeButton("إلغاء", null).show();
        });
    }

    private void openArtist(String artist) {
        if (artist == null || artist.trim().isEmpty()) return;
        artistFilter = artist;
        ((EditText) findViewById(R.id.search)).setText("");
        mode = M_ARTIST;
        refreshRows();
        ((ViewFlipper) findViewById(R.id.flipper)).setDisplayedChild(0);
    }

    private void openPlaylistByName(String name) {
        if (name == null) return;
        openPlaylist = name;
        ((EditText) findViewById(R.id.search)).setText("");
        mode = M_PLAYLIST_SONGS;
        refreshRows();
        ((ViewFlipper) findViewById(R.id.flipper)).setDisplayedChild(0);
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private void setupSkipButtons() {
        Handler h = new Handler(android.os.Looper.getMainLooper());
        Runnable[] repeat = new Runnable[1];
        View.OnTouchListener tl = (v, ev) -> {
            int delta = v.getId() == R.id.btn_rew ? -5000 : 5000;
            switch (ev.getAction()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    v.setPressed(true);
                    skipBy(delta);
                    repeat[0] = new Runnable() {
                        @Override public void run() { skipBy(delta); h.postDelayed(this, 300); }
                    };
                    h.postDelayed(repeat[0], 500);
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    v.setPressed(false);
                    if (repeat[0] != null) h.removeCallbacks(repeat[0]);
                    return true;
            }
            return false;
        };
        findViewById(R.id.btn_rew).setOnTouchListener(tl);
        findViewById(R.id.btn_fwd).setOnTouchListener(tl);
    }

    // ---------- open audio files from other apps (ACTION_VIEW) ----------
    private android.net.Uri pendingViewUri = null;

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.getStringExtra("play_uri") != null) {
            Song t = findByUri(intent.getStringExtra("play_uri"));
            if (t != null) {
                List<Song> one = new ArrayList<>();
                one.add(t);
                playList(one, 0, false);
                return;
            }
        }
        handleViewIntent(intent);
    }

    private void handleViewIntent(Intent i) {
        if (i == null) return;
        android.net.Uri u = null;
        if (Intent.ACTION_VIEW.equals(i.getAction())) {
            u = i.getData();
        } else if (Intent.ACTION_SEND.equals(i.getAction())) {
            try { u = (android.net.Uri) i.getParcelableExtra(Intent.EXTRA_STREAM); } catch (Throwable ignored) {}
        }
        if (u == null) return;
        if (isPlaylistUri(u, i)) { onPlaylistFilePicked(u); return; }
        if (Intent.ACTION_VIEW.equals(i.getAction())) {
            if (bound && svc != null) playExternal(u); else pendingViewUri = u;
        }
    }

    private boolean isPlaylistUri(android.net.Uri u, Intent i) {
        String mime = i == null ? null : i.getType();
        if (mime != null) {
            String m = mime.toLowerCase(java.util.Locale.ROOT);
            if (m.contains("mpegurl") || m.contains("x-scpls") || m.contains("m3u")) return true;
        }
        String n = rawDisplayName(u).toLowerCase(java.util.Locale.ROOT);
        if (n.endsWith(".m3u") || n.endsWith(".m3u8") || n.endsWith(".pls")) return true;
        String s = u.toString().toLowerCase(java.util.Locale.ROOT);
        return s.endsWith(".m3u") || s.endsWith(".m3u8") || s.endsWith(".pls");
    }

    private void playExternal(android.net.Uri u) {
        Song s = new Song();
        s.contentUri = u.toString();
        if ("file".equals(u.getScheme())) s.dataPath = u.getPath();

        String name = null;
        if ("content".equals(u.getScheme())) {
            try (android.database.Cursor c = getContentResolver().query(u, null, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    int ni = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                    if (ni >= 0) name = c.getString(ni);
                }
            } catch (Exception ignored) {}
        }
        if (name == null || name.trim().isEmpty()) name = u.getLastPathSegment();
        if (name == null || name.trim().isEmpty()) name = "أغنية من تطبيق تاني";
        int dot = name.lastIndexOf('.');
        if (dot > 0) name = name.substring(0, dot);
        s.title = name;
        s.artist = "فنان غير معروف";

        android.media.MediaMetadataRetriever mmr = new android.media.MediaMetadataRetriever();
        try {
            mmr.setDataSource(this, u);
            String d = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (d != null) s.durationMs = Long.parseLong(d);
            String a = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST);
            if (a != null && !a.trim().isEmpty()) s.artist = a;
            String t = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE);
            if (t != null && !t.trim().isEmpty()) s.title = t;
            byte[] pic = mmr.getEmbeddedPicture();
            if (pic != null) s.art = android.graphics.BitmapFactory.decodeByteArray(pic, 0, pic.length);
        } catch (Exception ignored) {
        } finally {
            try { mmr.release(); } catch (Exception ignored) {}
        }

        List<Song> one = new ArrayList<>();
        one.add(s);
        PlayerService.playlist = one;
        Intent pi = new Intent(this, PlayerService.class).setAction(PlayerService.A_PLAY_INDEX).putExtra("i", 0);
        startServiceCompat(pi);
        ((ViewFlipper) findViewById(R.id.flipper)).setDisplayedChild(1);
        h.postDelayed(this::refreshPlayerUi, 400);
        Toast.makeText(this, "بنشغل: " + s.title, Toast.LENGTH_SHORT).show();
    }

    // ---------- download audio from a link ----------
    private String pendingDlUrl = null;
    private String pendingDlQuality = null;

    private final android.content.BroadcastReceiver dlDone = new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context ctx, Intent i) {
            boolean ok = i.getBooleanExtra("ok", false);
            String msg = i.getStringExtra("msg");
            Toast.makeText(MainActivity.this, msg == null ? (ok ? "خلص" : "فشل") : msg, Toast.LENGTH_LONG).show();
            if (ok) loadSongs();
        }
    };

    private void registerDownloadReceiver() {
        android.content.IntentFilter f = new android.content.IntentFilter(DownloadService.A_DONE);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(dlDone, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(dlDone, f);
    }

    private void showDownloadDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);

        final EditText url = new EditText(this);
        url.setHint("حط اللينك هنا (ساوند كلاود / لينك أغنية مباشر...)");
        url.setSingleLine(true);
        url.setInputType(android.text.InputType.TYPE_TEXT_VARIATION_URI);
        box.addView(url);

        final android.widget.RadioGroup q = new android.widget.RadioGroup(this);
        android.widget.RadioButton hi = new android.widget.RadioButton(this);
        hi.setText("أعلى جودة متاحة");
        hi.setId(View.generateViewId());
        hi.setChecked(true);
        android.widget.RadioButton med = new android.widget.RadioButton(this);
        med.setText("جودة متوسطة (حجم أصغر)");
        med.setId(View.generateViewId());
        q.addView(hi);
        q.addView(med);
        box.addView(q);

        TextView note = new TextView(this);
        note.setText("حمّل بس المحتوى اللي مسموح ليك بيه — احترم حقوق الملكية وشروط كل موقع.");
        note.setTextSize(12f);
        note.setPadding(0, pad / 2, 0, 0);
        box.addView(note);

        new AlertDialog.Builder(this)
                .setTitle("نزّل أغنية من لينك")
                .setView(box)
                .setPositiveButton("نزّل", (d, w) -> {
                    String u = url.getText().toString().trim();
                    if (u.isEmpty()) return;
                    String low = u.toLowerCase(java.util.Locale.ROOT);
                    if (low.contains("spotify.com") || low.contains("anghami.com")) {
                        new AlertDialog.Builder(this)
                                .setTitle("مش هينفع للأسف")
                                .setMessage("سبوتيفاي وأنغامي محميين بـ DRM — التحميل منهم مستحيل تقنيًا. ساوند كلاود والمواقع المشابهة ولينكات الأغاني المباشرة (mp3/m4a) شغالة.")
                                .setPositiveButton("تمام", null)
                                .show();
                        return;
                    }
                    String quality = q.getCheckedRadioButtonId() == med.getId() ? "medium" : "high";
                    if (Build.VERSION.SDK_INT < 29
                            && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                        pendingDlUrl = u;
                        pendingDlQuality = quality;
                        requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 10);
                        return;
                    }
                    startDownload(u, quality);
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void startDownload(String u, String quality) {
        Intent di = new Intent(this, DownloadService.class)
                .setAction(DownloadService.A_DOWNLOAD)
                .putExtra("url", u)
                .putExtra("quality", quality);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(di); else startService(di);
        Toast.makeText(this, "بدأ التحميل — هتلاقي الإشعار فوق", Toast.LENGTH_SHORT).show();
    }

    // ---------- now-playing meta line (name / size / quality) ----------
    private final java.util.Map<String, String> sizeCache = new java.util.HashMap<>();

    private void updateSongMetaLine(Song s) {
        TextView tv = findViewById(R.id.np_meta);
        if (tv == null) return;
        String size = sizeCache.get(s.contentUri);
        String ext = fileExt(s).toUpperCase(java.util.Locale.ROOT);
        String q = s.bitrateKbps > 0 ? (s.bitrateKbps + " كيلوبت/ث") : "";
        String line = buildMetaLine(size, q, ext);
        tv.setText(line);
        tv.setVisibility(line.isEmpty() ? View.GONE : View.VISIBLE);
        if (size == null) {
            new Thread(() -> {
                String sz = querySize(s);
                if (sz != null) {
                    sizeCache.put(s.contentUri, sz);
                    runOnUiThread(() -> {
                        if (bound && svc != null && svc.current() == s) updateSongMetaLine(s);
                    });
                }
            }).start();
        }
    }

    // One value+unit pair per run, wrapped in RLM marks with a non-breaking space between the
    // number and its Arabic unit, so bidi can never split "10.6 ميجا" or detach the word from
    // the number. Order: size, then bitrate, then format (right to left on an RTL screen).
    private static String metaRun(String s) {
        if (s == null || s.isEmpty()) return "";
        return "\u200F" + s.replace(" ", "\u00A0") + "\u200F";
    }

    private static String buildMetaLine(String size, String bitrate, String format) {
        StringBuilder sb = new StringBuilder("\u200F");
        String[] parts = {size, bitrate, format};
        for (String p : parts) {
            if (p == null || p.isEmpty()) continue;
            if (sb.length() > 1) sb.append(" • ");
            sb.append(metaRun(p));
        }
        return sb.length() <= 1 ? "" : sb.toString();
    }

    private String querySize(Song s) {
        try (android.database.Cursor c = getContentResolver().query(android.net.Uri.parse(s.contentUri),
                new String[]{android.provider.MediaStore.Audio.Media.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                long bytes = c.getLong(0);
                if (bytes >= 1024 * 1024) return String.format(java.util.Locale.US, "%.1f ميجا", bytes / 1048576.0);
                if (bytes > 0) return (bytes / 1024) + " كيلو";
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private String fileExt(Song s) {
        String p = s.dataPath != null ? s.dataPath : s.contentUri;
        int d = p.lastIndexOf('.');
        if (d > 0 && d < p.length() - 1) {
            String e = p.substring(d + 1);
            if (e.length() <= 5) return e;
        }
        return "";
    }

    // ---------- display overrides ----------
    private void applyMetaOverrides(List<Song> list) {
        for (Song x : list) {
            String[] o = LibraryStore.getMetaOverride(this, x.contentUri);
            if (o != null) {
                if (o[0] != null && !o[0].isEmpty()) x.title = o[0];
                if (o[1] != null && !o[1].isEmpty()) x.artist = o[1];
            }
        }
    }

    // ---------- song file operations ----------
    private Runnable pendingWriteOp = null;
    private Song pendingDeleteSong = null;

    private void showSongOptions(Song s) {
        String[] allKeys = SongMenuSpec.keys();
        String[] allLabels = SongMenuSpec.labels();
        Set<String> enabled = prefs().getStringSet("song_menu", null);
        List<String> keys = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < allKeys.length; i++) {
            if (!SongMenuSupport.isSupported(allKeys[i])) continue;
            if (enabled != null && !enabled.contains(allKeys[i])) continue;
            keys.add(allKeys[i]);
            labels.add(allLabels[i]);
        }
        new AlertDialog.Builder(this)
                .setTitle(Names.title(this, s))
                .setItems(labels.toArray(new String[0]), (d, w) -> songMenuAction(keys.get(w), s))
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void songMenuAction(String key, Song s) {
        switch (key) {
            case "edit_tags": showEditTags(s); break;
            case "playlist": buildAddToPlaylistDialog(s); break;
            case "artist_art": fetchArtistArt(s, null, s.displayArtist()); break;
            case "info": showSongInfo(s); break;
            case "share": shareSong(s); break;
            case "copy_name": copySongName(s); break;
            case "play_next": playNextSong(s); break;
            case "queue_end": addSongToQueue(s); break;
            case "repeat_one": repeatThisSong(s); break;
            case "speed": showSpeedDialog(); break;
            case "rename_file": showRenameDialog(s); break;
            case "move_folder": showMoveFolderDialog(s); break;
            case "delete": confirmDeleteSong(s); break;
            case "ringtone": setAsRingtone(s); break;
            case "shortcut": addShortcutFor(s); break;
            case "exclude": excludeFromScan(s); break;
            case "shuffle_adv": showAdvancedShuffle(); break;
            case "preview": previewSong(s); break;
            case "stop_after": stopAfterThis(); break;
            default: break;
        }
    }

    private void setAsRingtone(Song s) {
        if (Build.VERSION.SDK_INT >= 23 && !android.provider.Settings.System.canWrite(this)) {
            Toast.makeText(this, "اسمح بتعديل إعدادات النظام الأول من إعدادات نغم", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            android.media.RingtoneManager.setActualDefaultRingtoneUri(this,
                    android.media.RingtoneManager.TYPE_RINGTONE, android.net.Uri.parse(s.contentUri));
            Toast.makeText(this, "اتظبطت نغمة رنين: " + Names.title(this, s), Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, "الجهاز ده مش سامح بتغيير نغمة الرنين", Toast.LENGTH_LONG).show();
        }
    }

    private void addShortcutFor(Song s) {
        if (Build.VERSION.SDK_INT < 26) {
            Toast.makeText(this, "الاختصارات محتاجة أندرويد 8 أو أحدث", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            android.content.pm.ShortcutManager sm = getSystemService(android.content.pm.ShortcutManager.class);
            if (sm == null || !sm.isRequestPinShortcutSupported()) {
                Toast.makeText(this, "اللانشر على الجهاز ده مش بيدعم الاختصارات", Toast.LENGTH_LONG).show();
                return;
            }
            Intent i = new Intent(this, MainActivity.class)
                    .setAction(Intent.ACTION_VIEW)
                    .putExtra("play_uri", s.contentUri);
            android.content.pm.ShortcutInfo si = new android.content.pm.ShortcutInfo.Builder(
                    this, "song-" + Math.abs(s.contentUri.hashCode()))
                    .setShortLabel(Names.title(this, s))
                    .setIcon(android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_music))
                    .setIntent(i)
                    .build();
            sm.requestPinShortcut(si, null);
            Toast.makeText(this, "وافق على الاختصار من الرسالة اللي هتظهر", Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, "مش قادر أضيف اختصار على الجهاز ده", Toast.LENGTH_LONG).show();
        }
    }

    private void excludeFromScan(Song s) {
        if (s.dataPath == null) return;
        File dir = new File(s.dataPath).getParentFile();
        if (dir == null) return;
        Set<String> ex = new HashSet<>(prefs().getStringSet("excluded_dirs", new HashSet<>()));
        ex.add(dir.getAbsolutePath());
        prefs().edit().putStringSet("excluded_dirs", ex).apply();
        Toast.makeText(this, "المجلد «" + dir.getName() + "» اتبعد عن الفحص", Toast.LENGTH_SHORT).show();
        rescanQuietly();
    }

    private void folderMenuAction(String key, String path, List<Song> tracks, String folderName) {
        switch (key) {
            case "play_all": playList(tracks, 0, true); break;
            case "add_all_pl": buildAddManyToPlaylistDialog(tracks, folderName); break;
            case "shortcut": addShortcutFor(tracks.get(0)); break;
            case "rename": renameFolder(new File(path)); break;
            case "exclude": excludeDir(path); break;
            case "shuffle_adv": showAdvancedShuffle(); break;
            case "share": shareFolder(folderName, tracks); break;
            case "speed": showSpeedDialog(); break;
            case "stop_after": stopAfterThis(); break;
            default: break;
        }
    }

    private void excludeDir(String path) {
        Set<String> ex = new HashSet<>(prefs().getStringSet("excluded_dirs", new HashSet<>()));
        ex.add(path);
        prefs().edit().putStringSet("excluded_dirs", ex).apply();
        Toast.makeText(this, "المجلد «" + new File(path).getName() + "» اتبعد عن الفحص", Toast.LENGTH_SHORT).show();
        rescanQuietly();
    }

    private void renameFolder(File dir) {
        final EditText in = new EditText(this);
        in.setText(dir.getName());
        new AlertDialog.Builder(this)
                .setTitle("اسم المجلد الجديد")
                .setView(in)
                .setPositiveButton("حفظ", (d, w) -> {
                    String n = in.getText().toString().trim();
                    if (n.isEmpty()) return;
                    File target = new File(dir.getParentFile(), n);
                    boolean ok = false;
                    try { ok = dir.renameTo(target); } catch (Throwable ignored) {}
                    Toast.makeText(this, ok ? "اتغير اسم المجلد"
                            : "أندرويد منع تغيير اسم المجلد من نغم — جرّب من مدير الملفات", Toast.LENGTH_LONG).show();
                    if (ok) rescanQuietly();
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void shareFolder(String folderName, List<Song> tracks) {
        StringBuilder sb = new StringBuilder();
        for (Song s : tracks) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(s.title).append(" — ").append(s.displayArtist());
        }
        Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, folderName)
                .putExtra(Intent.EXTRA_TEXT, "«" + folderName + "» من نغم:\n" + sb);
        try { startActivity(Intent.createChooser(i, "شير المجلد")); } catch (Throwable ignored) {}
    }

    private void showAdvancedShuffle() {
        String[] opts = {"خلط كل الأغاني", "خلط مع الحفاظ على ترتيب الألبومات", "خلط مع الحفاظ على ترتيب الفنانين"};
        new AlertDialog.Builder(this)
                .setTitle("خلط متقدم")
                .setItems(opts, (d, w) -> {
                    if (!bound || svc == null) { Toast.makeText(this, "شغّل أغنية الأول", Toast.LENGTH_SHORT).show(); return; }
                    svc.reshuffle(w == 0 ? "all" : w == 1 ? "albums" : "artists");
                    Toast.makeText(this, "اتخلطت القائمة", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void previewSong(Song s) {
        if (!bound || svc == null) { Toast.makeText(this, "استنى ثانية وجرب تاني", Toast.LENGTH_SHORT).show(); return; }
        svc.previewSong(s);
        ((ViewFlipper) findViewById(R.id.flipper)).setDisplayedChild(1);
        Toast.makeText(this, "معاينة 30 ثانية", Toast.LENGTH_SHORT).show();
    }

    private void stopAfterThis() {
        if (!bound || svc == null) { Toast.makeText(this, "استنى ثانية وجرب تاني", Toast.LENGTH_SHORT).show(); return; }
        svc.stopAfterCurrent();
        Toast.makeText(this, "هيقف بعد الأغنية دي", Toast.LENGTH_SHORT).show();
    }

    private void shareSong(Song s) {
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("audio/*");
            i.putExtra(Intent.EXTRA_STREAM, android.net.Uri.parse(s.contentUri));
            i.putExtra(Intent.EXTRA_SUBJECT, s.title);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "شير الأغنية"));
        } catch (Throwable t) {
            Toast.makeText(this, "مفيش تطبيق يقدر يشير الأغنية", Toast.LENGTH_SHORT).show();
        }
    }

    private void copySongName(Song s) {
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("اسم الأغنية", s.title));
            Toast.makeText(this, "اتنسخ اسم الأغنية", Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, "مش قادر أنسخ", Toast.LENGTH_SHORT).show();
        }
    }

    // ---------- queue helpers ----------
    private void playNextSong(Song s) {
        if (!bound || svc == null || PlayerService.playlist == null || PlayerService.playlist.isEmpty()) {
            List<Song> one = new ArrayList<>();
            one.add(s);
            playList(one, 0, true);
            return;
        }
        svc.playNext(s);
        Toast.makeText(this, "هتشتغل بعد اللي شغالة", Toast.LENGTH_SHORT).show();
        refreshRows();
    }

    private void addSongToQueue(Song s) {
        if (!bound || svc == null || PlayerService.playlist == null || PlayerService.playlist.isEmpty()) {
            List<Song> one = new ArrayList<>();
            one.add(s);
            playList(one, 0, true);
            return;
        }
        svc.addToQueue(s);
        Toast.makeText(this, "اتضافت لآخر قائمة الانتظار", Toast.LENGTH_SHORT).show();
        refreshRows();
    }

    private void repeatThisSong(Song s) {
        prefs().edit().putString("repeat", "one").apply();
        updateRepeatButton();
        if (!bound || svc == null) return;
        if (svc.current() != null && s.contentUri.equals(svc.current().contentUri)) {
            Toast.makeText(this, "الأغنية دي هتتكرر", Toast.LENGTH_SHORT).show();
            return;
        }
        List<Song> cur = PlayerService.playlist;
        if (cur != null) {
            for (int i = 0; i < cur.size(); i++) {
                if (s.contentUri.equals(cur.get(i).contentUri)) {
                    Intent it = new Intent(this, PlayerService.class).setAction(PlayerService.A_PLAY_INDEX).putExtra("i", i);
                    if (Build.VERSION.SDK_INT >= 26) startForegroundService(it); else startService(it);
                    Toast.makeText(this, "هتتكرر", Toast.LENGTH_SHORT).show();
                    return;
                }
            }
        }
        List<Song> one = new ArrayList<>();
        one.add(s);
        playList(one, 0, true);
        Toast.makeText(this, "هتتكرر", Toast.LENGTH_SHORT).show();
    }

    // ---------- full tag editing ----------
    private static final int REQ_COVER = 17;
    private Song coverSong;
    private android.net.Uri coverUri;
    private ImageView coverPreview;

    private void showEditTags(final Song s) {
        coverSong = s;
        coverUri = null;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(18);
        box.setPadding(pad, dp(8), pad, 0);

        TextView facts = new TextView(this);
        String ext = fileExt(s).toUpperCase(java.util.Locale.ROOT);
        StringBuilder f = new StringBuilder();
        if (!ext.isEmpty()) f.append(ext);
        if (s.bitrateKbps > 0) f.append(f.length() > 0 ? " • " : "").append(s.bitrateKbps).append(" كيلوبت/ث");
        f.append(f.length() > 0 ? " • " : "").append(fmt((int) s.durationMs));
        List<String> inPl = LibraryStore.playlistsContaining(this, s.contentUri);
        if (!inPl.isEmpty()) {
            f.append("\nفي قوائم: ");
            for (int i = 0; i < inPl.size(); i++) { if (i > 0) f.append("، "); f.append(inPl.get(i)); }
        }
        facts.setText(f.toString());
        facts.setTextSize(11.5f);
        facts.setTextColor(0xFF8A8AA0);
        facts.setPadding(0, 0, 0, dp(8));
        box.addView(facts);

        final EditText t = new EditText(this);
        t.setText(s.title);
        t.setHint("اسم الأغنية");
        box.addView(t);

        final EditText a = new EditText(this);
        a.setText(s.artist != null && !s.artist.equals("<unknown>") ? s.artist : "");
        a.setHint("الفنان");
        box.addView(a);

        String[] extra = queryAlbumYear(s);
        final EditText al = new EditText(this);
        al.setText(extra[0]);
        al.setHint("الألبوم");
        box.addView(al);

        final EditText yr = new EditText(this);
        yr.setText(extra[1]);
        yr.setHint("السنة (مثال 2024)");
        yr.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        box.addView(yr);

        coverPreview = new ImageView(this);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(dp(84), dp(84));
        plp.topMargin = dp(6);
        coverPreview.setLayoutParams(plp);
        coverPreview.setScaleType(ImageView.ScaleType.CENTER_CROP);
        coverPreview.setImageBitmap(s.art);
        box.addView(coverPreview);

        Button pick = new Button(this);
        pick.setText("اختار صورة غلاف");
        pick.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.setType("image/*");
            i.addCategory(Intent.CATEGORY_OPENABLE);
            try { startActivityForResult(Intent.createChooser(i, "صورة الغلاف"), REQ_COVER); }
            catch (Throwable th) { Toast.makeText(this, "مفيش تطبيق صور", Toast.LENGTH_SHORT).show(); }
        });
        box.addView(pick);

        TextView note = new TextView(this);
        note.setText("الاسم والفنان والألبوم والسنة بيتكتبوا جوه ملف الأغنية نفسه (MP3 / FLAC / M4A) وفي مكتبة الموبايل، والغلاف بيتحفظ جوه الملف كمان.\n\nالأمان: بنبني الملف الجديد ونتحقق منه (الصوت ما اتغيرش + التاجات اتقرأت صح) وبنحتفظ بنسخة احتياطية من الأصل قبل أي كتابة — ولو أي خطوة فشلت بنرجّع الأصلي زي ما كان. ولو أندرويد رفض أو الصيغة مش مدعومة، البيانات بتتحفظ جوه نغم بس وبتفضل باينة.");
        note.setTextSize(11.5f);
        note.setTextColor(0xFF8A8AA0);
        box.addView(note);

        ScrollView sv = new ScrollView(this);
        sv.addView(box);

        new AlertDialog.Builder(this)
                .setTitle("بيانات «" + s.title + "»")
                .setView(sv)
                .setPositiveButton("حفظ", (d, w) -> {
                    String nt = t.getText().toString().trim();
                    String na = a.getText().toString().trim();
                    String nal = al.getText().toString().trim();
                    String nyr = yr.getText().toString().trim();
                    if (nt.isEmpty()) nt = s.title;
                    saveSongTags(s, nt, na, nal, nyr);
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private String[] queryAlbumYear(Song s) {
        String[] out = {"", ""};
        try (android.database.Cursor c = getContentResolver().query(android.net.Uri.parse(s.contentUri),
                new String[]{android.provider.MediaStore.Audio.Media.ALBUM, android.provider.MediaStore.Audio.Media.YEAR},
                null, null, null)) {
            if (c != null && c.moveToFirst()) {
                out[0] = c.getString(0) != null ? c.getString(0) : "";
                out[1] = c.getString(1) != null ? c.getString(1) : "";
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private void saveSongTags(Song s, String title, String artist, String album, String year) {
        // 1) in-app values always apply
        LibraryStore.setMetaOverride(this, s.contentUri, title, artist);
        s.title = title;
        if (!artist.isEmpty()) s.artist = artist;

        // 2) custom cover, stored inside the app
        if (coverUri != null) {
            try {
                File dir = new File(getFilesDir(), "covers");
                if (!dir.exists()) dir.mkdirs();
                String name = "c" + Math.abs(s.contentUri.hashCode()) + ".jpg";
                File out = new File(dir, name);
                try (java.io.InputStream in = getContentResolver().openInputStream(coverUri);
                     java.io.FileOutputStream fo = new java.io.FileOutputStream(out)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) fo.write(buf, 0, n);
                }
                LibraryStore.setCover(this, s.contentUri, out.getAbsolutePath());
                android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeFile(out.getAbsolutePath());
                if (b != null) s.art = android.graphics.Bitmap.createScaledBitmap(b, 300, 300, true);
            } catch (Throwable th) {
                Toast.makeText(this, "الغلاف ماتحفظش", Toast.LENGTH_SHORT).show();
            }
        }

        // 3) real tags inside the file + the system media database
        final android.net.Uri pickedCover = coverUri;
        Runnable op = () -> doWriteTags(s, title, artist, album, year, pickedCover);
        if (Build.VERSION.SDK_INT >= 30) {
            pendingWriteOp = op;
            requestWriteAccess(s);
        } else if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            pendingWriteOp = op;
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 17);
        } else {
            new Thread(op).start();
        }

        refreshRows();
        refreshPlayerUi();
        Toast.makeText(this, "بنكتب البيانات جوه الملف…", Toast.LENGTH_SHORT).show();
    }

    private void doWriteTags(Song s, String title, String artist, String album, String year, android.net.Uri pickedCover) {
        TagCodec.Tags t = new TagCodec.Tags();
        t.title = title;
        t.artist = artist;
        t.album = album;
        t.year = year;
        if (pickedCover != null) t.cover = TagWrite.coverBytes(this, pickedCover, 600);

        final TagWrite.Result r = TagWrite.run(this, s, t);
        final String kindName = TagWrite.kindName(r.kind);
        runOnUiThread(() -> {
            if (r.code == TagWrite.OK) {
                LibraryStore.clearMetaOverride(this, s.contentUri);
                Toast.makeText(this, "اتكتبت جوه الملف نفسه"
                        + (kindName.isEmpty() ? "" : " (" + kindName + ")")
                        + " — أي تطبيق تاني هيشوفها", Toast.LENGTH_LONG).show();
                loadSongs();
            } else if (r.code == TagWrite.UNSUPPORTED) {
                String fmt = kindName.isEmpty() ? fileExt(s).toUpperCase(java.util.Locale.ROOT) : kindName;
                Toast.makeText(this, "صيغة " + (fmt.isEmpty() ? "الملف" : fmt)
                        + " مش بنعرف نكتب جواها — البيانات اتحفظت جوه نغم بس", Toast.LENGTH_LONG).show();
            } else if (r.code == TagWrite.REFUSED) {
                Toast.makeText(this, "أندرويد منع الكتابة في الملف — البيانات اتحفظت جوه نغم بس", Toast.LENGTH_LONG).show();
            } else if (r.code == TagWrite.RESTORED) {
                Toast.makeText(this, r.msg + " — والبيانات اتحفظت جوه نغم بس", Toast.LENGTH_LONG).show();
            } else if (r.code == TagWrite.TRIM) {
                Toast.makeText(this, r.msg + " — والبيانات اتحفظت جوه نغم بس", Toast.LENGTH_LONG).show();
            } else if (r.code == TagWrite.BROKEN) {
                new AlertDialog.Builder(this)
                        .setTitle("الملف محتاج انتباه")
                        .setMessage(r.msg + "\n\nالنسخة الأصلية محفوظة في:\n" + r.backupPath
                                + "\n\nابعتلي الرسالة دي وأنا أظبطها.")
                        .setPositiveButton("تمام", null)
                        .show();
            } else {
                Toast.makeText(this, "الكتابة في الملف فشلت (" + r.msg + ") — البيانات اتحفظت جوه نغم بس", Toast.LENGTH_LONG).show();
            }
        });
    }

    private void showSongInfo(Song s) {
        new Thread(() -> {
            String size = querySize(s);
            String ext = fileExt(s).toUpperCase(java.util.Locale.ROOT);
            StringBuilder pls = new StringBuilder();
            for (String n : LibraryStore.getPlaylistNames(this)) {
                if (LibraryStore.getPlaylist(this, n).contains(s.contentUri)) {
                    if (pls.length() > 0) pls.append("، ");
                    pls.append(n);
                }
            }
            final String fSize = size;
            final String fPls = pls.length() > 0 ? pls.toString() : "مش في أي قائمة";
            String k = TagWrite.probeKind(this, s);
            final String fTag = TagCodec.KIND_NONE.equals(k)
                    ? "مش مدعومة للصيغة دي"
                    : "مدعومة (" + TagWrite.kindName(k) + ")";
            runOnUiThread(() -> new AlertDialog.Builder(this)
                    .setTitle("معلومات الأغنية")
                    .setMessage("الاسم: " + s.title
                            + "\nالفنان: " + s.displayArtist()
                            + (prefs().getBoolean("hide_extra_tags", false) ? "" :
                               "\nالألبوم: " + albumOf(s)
                            + "\nفنان الألبوم: " + (blank(s.albumArtist) ? s.displayArtist() : s.albumArtist)
                            + "\nالملحن: " + (blank(s.composer) ? "غير معروف" : s.composer)
                            + (s.year > 0 ? "\nالسنة: " + s.year : ""))
                            + "\nالحجم: " + (fSize != null ? fSize : "غير معروف")
                            + "\nالصيغة: " + (ext.isEmpty() ? "غير معروفة" : ext)
                            + "\nالجودة: " + (s.bitrateKbps > 0 ? s.bitrateKbps + " كيلوبت/ثانية" : "غير معروفة")
                            + "\nالمدة: " + fmt((int) s.durationMs)
                            + "\nموجودة في القوائم: " + fPls
                            + "\nالكتابة في الملف: " + fTag)
                    .setPositiveButton("تم", null)
                    .show());
        }).start();
    }

    private void showEditSongInfo(Song s) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        final EditText t = new EditText(this);
        t.setText(s.title);
        t.setHint("اسم الأغنية");
        box.addView(t);
        final EditText a = new EditText(this);
        a.setText(s.artist != null && !s.artist.equals("<unknown>") ? s.artist : "");
        a.setHint("الفنان");
        box.addView(a);
        TextView note = new TextView(this);
        note.setText("بيغيّر الاسم والفنان جوه نغم بس — مش بيعدل البيانات جوه ملف الأغنية نفسه (أندرويد 11+ بيمنع ده لتطبيقات زينا).");
        note.setTextSize(12f);
        box.addView(note);
        new AlertDialog.Builder(this)
                .setTitle("تعديل معلومات العرض")
                .setView(box)
                .setPositiveButton("حفظ", (d, w) -> {
                    String nt = t.getText().toString().trim();
                    String na = a.getText().toString().trim();
                    if (nt.isEmpty()) return;
                    LibraryStore.setMetaOverride(this, s.contentUri, nt, na);
                    s.title = nt;
                    if (!na.isEmpty()) s.artist = na;
                    refreshRows();
                    refreshPlayerUi();
                    Toast.makeText(this, "اتحفظت", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void showRenameDialog(Song s) {
        String cur = s.dataPath != null ? new File(s.dataPath).getName() : s.title;
        int dot = cur.lastIndexOf('.');
        final String ext = dot > 0 ? cur.substring(dot) : "";
        final EditText in = new EditText(this);
        in.setText(dot > 0 ? cur.substring(0, dot) : cur);
        new AlertDialog.Builder(this)
                .setTitle("اسم الملف الجديد" + (ext.isEmpty() ? "" : " (" + ext + ")"))
                .setView(in)
                .setPositiveButton("غيّر", (d, w) -> {
                    String nn = in.getText().toString().trim();
                    if (nn.isEmpty()) return;
                    renameSong(s, nn + ext);
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void renameSong(Song s, String newDisplayName) {
        if (Build.VERSION.SDK_INT >= 30) {
            pendingWriteOp = () -> doRename(s, newDisplayName);
            requestWriteAccess(s);
        } else if (Build.VERSION.SDK_INT == 29) {
            try {
                doRename(s, newDisplayName);
            } catch (Throwable t) {
                pendingWriteOp = () -> doRename(s, newDisplayName);
                requestWriteAccess(s);
            }
        } else {
            legacyRename(s, newDisplayName);
        }
    }

    private void doRename(Song s, String newDisplayName) {
        try {
            android.content.ContentValues v = new android.content.ContentValues();
            v.put(android.provider.MediaStore.Audio.Media.DISPLAY_NAME, newDisplayName);
            int n = getContentResolver().update(android.net.Uri.parse(s.contentUri), v, null, null);
            runOnUiThread(() -> {
                Toast.makeText(this, n > 0 ? "اتغير اسم الملف" : "مش قادر أغير الاسم", Toast.LENGTH_SHORT).show();
                h.postDelayed(this::loadSongs, 700);
            });
        } catch (Throwable t) {
            runOnUiThread(() -> Toast.makeText(this, "إعادة التسمية فشلت — أندرويد مانع التعديل على الملف ده", Toast.LENGTH_LONG).show());
        }
    }

    private void legacyRename(Song s, String newDisplayName) {
        new Thread(() -> {
            try {
                if (s.dataPath == null) throw new Exception("no path");
                File old = new File(s.dataPath);
                File target = new File(old.getParentFile(), newDisplayName);
                if (!old.renameTo(target)) throw new Exception("rename");
                android.content.ContentValues v = new android.content.ContentValues();
                v.put(android.provider.MediaStore.Audio.Media.DATA, target.getAbsolutePath());
                v.put(android.provider.MediaStore.Audio.Media.DISPLAY_NAME, newDisplayName);
                getContentResolver().update(android.net.Uri.parse(s.contentUri), v, null, null);
                runOnUiThread(() -> {
                    Toast.makeText(this, "اتغير اسم الملف", Toast.LENGTH_SHORT).show();
                    loadSongs();
                });
            } catch (Throwable t) {
                runOnUiThread(() -> Toast.makeText(this, "إعادة التسمية فشلت", Toast.LENGTH_SHORT).show());
            }
        }).start();
    }

    private void showMoveFolderDialog(Song s) {
        List<String> dirs = new ArrayList<>();
        for (Song x : songs) {
            if (x.dataPath != null) {
                String parent = new File(x.dataPath).getParent();
                if (parent != null && !dirs.contains(parent)) dirs.add(parent);
            }
        }
        if (dirs.isEmpty()) {
            Toast.makeText(this, "مفيش مجلدات متاحة", Toast.LENGTH_SHORT).show();
            return;
        }
        java.util.Collections.sort(dirs);
        String[] names = new String[dirs.size()];
        for (int i = 0; i < dirs.size(); i++) names[i] = new File(dirs.get(i)).getName() + "  (" + dirs.get(i) + ")";
        new AlertDialog.Builder(this)
                .setTitle("نقل «" + s.title + "» لمجلد:")
                .setItems(names, (d, w) -> moveSong(s, dirs.get(w)))
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void moveSong(Song s, String absDir) {
        if (Build.VERSION.SDK_INT >= 29) {
            String rel = absDir;
            int i = rel.indexOf("/storage/emulated/0/");
            if (i >= 0) rel = rel.substring(i + "/storage/emulated/0/".length());
            final String relPath = rel;
            Runnable op = () -> doMove(s, relPath);
            if (Build.VERSION.SDK_INT >= 30) {
                pendingWriteOp = op;
                requestWriteAccess(s);
            } else {
                try { op.run(); } catch (Throwable t) { pendingWriteOp = op; requestWriteAccess(s); }
            }
        } else {
            legacyMove(s, absDir);
        }
    }

    private void doMove(Song s, String relPath) {
        try {
            android.content.ContentValues v = new android.content.ContentValues();
            v.put(android.provider.MediaStore.Audio.Media.RELATIVE_PATH, relPath);
            int n = getContentResolver().update(android.net.Uri.parse(s.contentUri), v, null, null);
            runOnUiThread(() -> {
                Toast.makeText(this, n > 0 ? "اتنقلت الأغنية" : "النقل فشل", Toast.LENGTH_SHORT).show();
                h.postDelayed(this::loadSongs, 700);
            });
        } catch (Throwable t) {
            runOnUiThread(() -> Toast.makeText(this, "النقل فشل — أندرويد مانع النقل للملف ده", Toast.LENGTH_LONG).show());
        }
    }

    private void legacyMove(Song s, String absDir) {
        new Thread(() -> {
            try {
                if (s.dataPath == null) throw new Exception("no path");
                File old = new File(s.dataPath);
                File target = new File(absDir, old.getName());
                java.io.FileInputStream fis = new java.io.FileInputStream(old);
                java.io.FileOutputStream fos = new java.io.FileOutputStream(target);
                byte[] buf = new byte[16384];
                int r;
                while ((r = fis.read(buf)) != -1) fos.write(buf, 0, r);
                fos.close();
                fis.close();
                //noinspection ResultOfMethodCallIgnored
                old.delete();
                getContentResolver().delete(android.net.Uri.parse(s.contentUri), null, null);
                android.media.MediaScannerConnection.scanFile(this,
                        new String[]{target.getAbsolutePath()}, null, null);
                runOnUiThread(() -> {
                    Toast.makeText(this, "اتنقلت الأغنية", Toast.LENGTH_SHORT).show();
                    h.postDelayed(this::loadSongs, 900);
                });
            } catch (Throwable t) {
                runOnUiThread(() -> Toast.makeText(this, "النقل فشل", Toast.LENGTH_SHORT).show());
            }
        }).start();
    }

    private void confirmDeleteSong(Song s) {
        new AlertDialog.Builder(this)
                .setTitle("مسح «" + s.title + "» من الموبايل؟")
                .setMessage("الملف هيتمسح من الجهاز نهائيًا.")
                .setPositiveButton("امسح", (d, w) -> deleteSong(s))
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void deleteSong(Song s) {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                android.app.PendingIntent pi = android.provider.MediaStore.createDeleteRequest(
                        getContentResolver(), java.util.Collections.singletonList(android.net.Uri.parse(s.contentUri)));
                pendingDeleteSong = s;
                startIntentSenderForResult(pi.getIntentSender(), 15, null, 0, 0, 0);
            } catch (Throwable t) {
                Toast.makeText(this, "المسح محتاج موافقة النظام وفشل طلبها", Toast.LENGTH_LONG).show();
            }
        } else {
            new Thread(() -> {
                boolean ok = false;
                try {
                    if (s.dataPath != null) ok = new File(s.dataPath).delete();
                    getContentResolver().delete(android.net.Uri.parse(s.contentUri), null, null);
                } catch (Throwable ignored) {}
                final boolean fOk = ok;
                runOnUiThread(() -> {
                    Toast.makeText(this, fOk ? "اتمسحت" : "اتشالت من المكتبة (الملف ممكن يكون محمي)", Toast.LENGTH_SHORT).show();
                    h.postDelayed(this::loadSongs, 500);
                });
            }).start();
        }
    }

    private void requestWriteAccess(Song s) {
        try {
            android.app.PendingIntent pi = android.provider.MediaStore.createWriteRequest(
                    getContentResolver(), java.util.Collections.singletonList(android.net.Uri.parse(s.contentUri)));
            startIntentSenderForResult(pi.getIntentSender(), 16, null, 0, 0, 0);
        } catch (Throwable t) {
            pendingWriteOp = null;
            Toast.makeText(this, "أندرويد رفض طلب إذن التعديل", Toast.LENGTH_LONG).show();
        }
    }

    private void refreshNotif() { send(PlayerService.A_REFRESH_NOTIF); }

    interface Picked { void pick(String v); }

    private View radioGroup(Context c, String title, String[] values, String[] labels, String current, Picked cb) {
        LinearLayout wrap = new LinearLayout(c);
        wrap.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(c);
        t.setText(title);
        t.setTextSize(16);
        t.setPadding(0, 18, 0, 6);
        wrap.addView(t);
        RadioGroup rg = new RadioGroup(c);
        int sel = 0;
        for (int i = 0; i < values.length; i++) {
            android.widget.RadioButton rb = new android.widget.RadioButton(c);
            rb.setText(labels[i]);
            rb.setId(i + 100);
            rg.addView(rb);
            if (values[i].equals(current)) sel = i;
        }
        rg.check(sel + 100);
        rg.setOnCheckedChangeListener((g, id) -> cb.pick(values[id - 100]));
        wrap.addView(rg);
        return wrap;
    }

    interface Done { void done(); }

    private void showColorPicker(String prefKey, String title, Done after) {
        int[] colors = {0xFFFFFFFF, 0xFF7C4DFF, 0xFF03A9F4, 0xFF4CAF50, 0xFFFF5252, 0xFFFFC107, 0xFFFF4081, 0xFF202028};
        String[] names = {"أبيض", "بنفسجي", "أزرق", "أخضر", "أحمر", "ذهبي", "وردي", "أسود"};
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(names, (d, which) -> {
                    prefs().edit().putInt(prefKey, colors[which]).apply();
                    after.done();
                })
                .show();
    }

    // ---------- app theme ----------
    private void applyAppTheme() {
        String th = prefs().getString("app_theme", "dark");
        boolean dark = !"light".equals(th);
        View root = findViewById(R.id.flipper);
        if (root == null) return;
        int bg = "amoled".equals(th) ? 0xFF000000 : (dark ? 0xFF12121C : 0xFFFAFAFA);
        root.setBackgroundColor(bg);
        findViewById(R.id.menu_panel).setBackgroundColor(dark ? 0xFF1E1E2E : 0xFFFFFFFF);
        tint(root, dark);
        if (bound && svc != null && svc.current() != null) applyArtColors(svc.current());
    }

    private void tint(View v, boolean dark) {
        if (v instanceof TextView && !(v instanceof Button) && !(v instanceof EditText) && !(v instanceof android.widget.CheckBox)) {
            Integer id = v.getId();
            if (id != R.id.np_meta && id != R.id.np_playlists && id != R.id.np_artist
                    && id != R.id.np_pl_pos && id != R.id.np_pl_name
                    && id != R.id.time_cur && id != R.id.time_total
                    && id != R.id.lyr_hint && id != R.id.lyr_cur && id != R.id.lyr_prev && id != R.id.lyr_next) {
                ((TextView) v).setTextColor(dark ? 0xFFFFFFFF : 0xFF202028);
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) tint(g.getChildAt(i), dark);
        }
    }

    private String fmt(int ms) {
        int s = ms / 1000;
        return (s / 60) + ":" + String.format("%02d", s % 60);
    }

    // ---------- adapter ----------
    class RowAdapter extends BaseAdapter {
        @Override public int getCount() {
            if (mode == M_FOLDERS) return folderRows.size();
            if (mode == M_PLAYLISTS) return playlistRows.size();
            if (mode == M_ARTISTS || mode == M_ALBUMS || mode == M_GROUP_ALBUMS) return browseRows.size();
            return filtered.size();
        }
        @Override public Object getItem(int i) { return null; }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View v, ViewGroup parent) {
            if (v == null) v = getLayoutInflater().inflate(R.layout.item_song, parent, false);
            TextView t = v.findViewById(R.id.item_title);
            TextView a = v.findViewById(R.id.item_artist);
            TextView d = v.findViewById(R.id.item_dur);
            ImageView art = v.findViewById(R.id.item_art);
            boolean dark = !"light".equals(prefs().getString("app_theme", "dark"));
            int main = dark ? 0xFFFFFFFF : 0xFF202028;
            int dim = dark ? 0xFFB0B0C0 : 0xFF606070;

            if (mode == M_FOLDERS) {
                String path = folderRows.get(i);
                int count = 0;
                for (Song s : songs) if (s.dataPath != null && s.dataPath.startsWith(path + "/")) count++;
                art.setImageResource(R.drawable.ic_folder);
                t.setText(new File(path).getName());
                a.setText(count + " أغنية — " + path);
                d.setText("");
                v.findViewById(R.id.item_menu).setVisibility(View.GONE);
                t.setTextColor(main); a.setTextColor(dim);
                return v;
            }
            if (mode == M_PLAYLISTS) {
                String name = playlistRows.get(i);
                if (i <= 1) {
                    art.setImageResource(i == 0 ? R.drawable.ic_add : R.drawable.ic_queue);
                } else {
                    android.graphics.Bitmap pb = playlistArtBitmap(name);
                    if (pb != null) art.setImageBitmap(pb);
                    else art.setImageResource(R.drawable.ic_queue);
                }
                t.setText(name);
                a.setText(i <= 1 ? "" : LibraryStore.getPlaylist(MainActivity.this, name).size() + " أغنية");
                d.setText("");
                v.findViewById(R.id.item_menu).setVisibility(View.GONE);
                t.setTextColor(main); a.setTextColor(dim);
                return v;
            }

            if (mode == M_ARTISTS || mode == M_ALBUMS || mode == M_GROUP_ALBUMS) {
                String name = browseRows.get(i);
                Integer cObj = grpSongs.get(name);
                int count = cObj == null ? 0 : cObj;
                Integer aObj = grpAlbums.get(name);
                int albCount = aObj == null ? 0 : aObj;
                Long dObj = grpDur.get(name);
                long dur = dObj == null ? 0 : dObj;
                Song first = grpFirst.get(name);
                if (!prefs().getBoolean("show_album_art", true)) art.setImageResource(R.drawable.ic_album);
                else if (first != null && first.art != null) art.setImageBitmap(first.art);
                else {
                    int fallback = mode == M_ARTISTS ? R.drawable.ic_person
                            : mode == M_GROUP_ALBUMS ? (ALL_ROW.equals(name) ? R.drawable.ic_queue : R.drawable.ic_album)
                            : R.drawable.ic_album;
                    art.setImageResource(fallback);
                    final View listParent = parent;
                    ArtLoader.request(MainActivity.this, first, () -> listParent.post(() -> notifyDataSetChanged()));
                }
                if (ALL_ROW.equals(name)) {
                    t.setText("كل أغاني " + groupValue);
                    a.setText(count + " أغنية في " + albCount + " ألبوم • " + fmt((int) dur));
                } else if (mode == M_ARTISTS) {
                    t.setText(name);
                    a.setText(count + " أغنية • " + albCount + " ألبوم • " + fmt((int) dur));
                } else if (mode == M_GROUP_ALBUMS) {
                    t.setText(name);
                    a.setText(count + " أغنية • " + fmt((int) dur));
                } else {
                    t.setText(name);
                    a.setText(count + " أغنية • " + albCount + " فنان • " + fmt((int) dur));
                }
                d.setText("");
                v.findViewById(R.id.item_menu).setVisibility(View.GONE);
                t.setTextColor(main); a.setTextColor(dark ? 0xFF9C8FD6 : 0xFF6B5B9A);
                return v;
            }

            Song s = filtered.get(i);
            final Song rowSong = s;
            TextView rowMenu = v.findViewById(R.id.item_menu);
            rowMenu.setVisibility(View.VISIBLE);
            rowMenu.setOnClickListener(m -> showSongOptions(rowSong));
            t.setText(Names.title(MainActivity.this, s));
            String extra = "";
            if (mode == M_MOST || mode == M_LEAST) extra = " (" + LibraryStore.getCount(MainActivity.this, s.contentUri) + " مرة)";
            a.setText(s.displayArtist() + extra);
            d.setText(fmt((int) s.durationMs));
            if (!prefs().getBoolean("show_album_art", true)) art.setImageResource(R.drawable.default_art);
            else if (s.art != null) art.setImageBitmap(s.art);
            else {
                art.setImageResource(R.drawable.default_art);
                final View listParent = parent;
                ArtLoader.request(MainActivity.this, s, () -> listParent.post(() -> notifyDataSetChanged()));
            }
            boolean isCurrent = mode == M_QUEUE && bound && svc != null && svc.getIndex() == i;
            t.setTextColor(isCurrent ? 0xFF7C4DFF : main);
            a.setTextColor(dim);
            d.setTextColor(dim);
            return v;
        }
    }
}
