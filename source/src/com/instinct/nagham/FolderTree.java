package com.instinct.nagham;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

// Folder tree built from the audio files MediaStore knows about, plus their
// ancestor folders up to the storage root. Selections are prefix-based:
// selecting a folder includes every folder inside it.
public class FolderTree {

    public static final String NONE = "__NONE__"; // sentinel: nothing selected

    public final Map<String, Set<String>> children = new TreeMap<>(); // dir -> direct subdirs
    public final Map<String, Integer> directCount = new HashMap<>();  // dir -> audio files directly in it
    public String root;

    public static FolderTree build(List<Song> songs, String storageRoot) {
        FolderTree t = new FolderTree();
        t.root = storageRoot;
        Set<String> all = new HashSet<>();
        for (Song s : songs) {
            if (s.dataPath == null) continue;
            File parent = new File(s.dataPath).getParentFile();
            if (parent == null) continue;
            String dir = parent.getAbsolutePath();
            t.directCount.put(dir, t.directCount.getOrDefault(dir, 0) + 1);
            // add dir + all ancestors up to root
            String cur = dir;
            while (cur != null && cur.startsWith(storageRoot) && !cur.equals(storageRoot)) {
                all.add(cur);
                String up = new File(cur).getParent();
                if (up == null || up.equals(cur)) break;
                cur = up;
            }
        }
        all.add(storageRoot);
        for (String d : all) {
            String up = new File(d).getParent();
            if (up == null) continue;
            t.children.computeIfAbsent(up, k -> new TreeSet<>()).add(d);
            t.children.computeIfAbsent(d, k -> new TreeSet<>());
        }
        return t;
    }

    public List<String> childrenOf(String dir) {
        Set<String> c = children.get(dir);
        return c == null ? new ArrayList<>() : new ArrayList<>(c);
    }

    public boolean isRoot(String dir) { return dir == null || dir.equals(root); }

    public String parentOf(String dir) {
        if (isRoot(dir)) return null;
        return new File(dir).getParent();
    }

    public int totalCount(String dir) {
        int n = directCount.getOrDefault(dir, 0);
        for (String c : childrenOf(dir)) n += totalCount(c);
        return n;
    }

    // ---------- selection semantics on the explicit set S ----------
    public static boolean effective(Set<String> S, String path) {
        for (String s : S) {
            if (NONE.equals(s)) return false;
            if (path.equals(s) || path.startsWith(s + "/")) return true;
        }
        return false;
    }

    public static void check(Set<String> S, String path) {
        S.remove(NONE);
        S.removeIf(s -> s.equals(path) || s.startsWith(path + "/"));
        if (!effective(S, path)) S.add(path);
    }

    public static void uncheck(FolderTree t, Set<String> S, String path) {
        if (S.remove(path)) {
            if (S.isEmpty()) S.add(NONE);
            return;
        }
        // checked only via an ancestor: split the nearest selected ancestor
        String ancestor = null;
        for (String s : S) {
            if (!NONE.equals(s) && path.startsWith(s + "/")) {
                if (ancestor == null || s.length() > ancestor.length()) ancestor = s;
            }
        }
        if (ancestor == null) return; // was not checked
        S.remove(ancestor);
        split(t, S, ancestor, path);
        if (S.isEmpty()) S.add(NONE);
    }

    // re-add everything under `dir` except the branch containing `target`
    private static void split(FolderTree t, Set<String> S, String dir, String target) {
        for (String c : t.childrenOf(dir)) {
            if (target.equals(c)) {
                // skip: this branch stays unselected
            } else if (target.startsWith(c + "/")) {
                split(t, S, c, target);
            } else {
                S.add(c);
            }
        }
    }

    public static boolean matches(Set<String> S, String folderPath) {
        for (String s : S) {
            if (NONE.equals(s)) return false;
            if (folderPath.equals(s) || folderPath.startsWith(s + "/")) return true;
        }
        return false;
    }

    public static boolean selectsEverything(Set<String> S) { return S.isEmpty(); }
    public static void selectAll(Set<String> S) { S.clear(); }
    public static void selectNone(Set<String> S) { S.clear(); S.add(NONE); }
}
