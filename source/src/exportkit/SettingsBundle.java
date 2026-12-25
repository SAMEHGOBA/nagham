package exportkit;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Writes and reads the settings part of an export.
 *
 * A caller hands in its own preferences as a plain Map (name -> Boolean/Integer/Long/String) and
 * gets back the JSON text. Nothing here knows about SharedPreferences, databases or Android.
 *
 * The file shape:
 *   { "app":"<id>", "version":2,
 *     "prefs": { "<key>": {"t":"b|i|l|s","v":<value>}, ... },
 *     "extras": { ... }            // only what the caller asked to include, e.g. "snippets"
 *   }
 *
 * Why {"t","v"} instead of a flat object: a settings file must not guess types on the way back in.
 * A string "1" and an integer 1 restore differently, and a wrong type crashes a settings screen.
 */
public final class SettingsBundle {

    /** Bumped when the shape changes. Import checks it and refuses a newer shape than it knows. */
    public static final int VERSION = 2;

    private SettingsBundle() { }

    /** Build the settings JSON. Keys outside the policy are left out and counted. */
    public static String write(String appId, Map<String, ?> prefs, ExportPolicy policy, Counts counts) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("app", appId);
        root.put("version", VERSION);

        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, ?> e : prefs.entrySet()) {
            String key = e.getKey();
            Object v = e.getValue();
            if (policy == null || !policy.exports(key, v)) {
                if (counts != null) {
                    if (policy != null && policy.isBlocked(key)) counts.refusedBlocked++;
                    else if (policy != null && policy.classify(key) == ExportPolicy.UNKNOWN) counts.refusedUnknown++;
                    else counts.refusedValue++;
                }
                continue;
            }
            Map<String, Object> o = new LinkedHashMap<>();
            if (v instanceof Boolean) { o.put("t", "b"); o.put("v", v); }
            else if (v instanceof Integer) { o.put("t", "i"); o.put("v", v); }
            else if (v instanceof Long) { o.put("t", "l"); o.put("v", v); }
            else if (v instanceof String) { o.put("t", "s"); o.put("v", v); }
            else {
                if (counts != null) counts.refusedValue++;   // a Set, a float: not carried, and that is fine
                continue;
            }
            out.put(key, o);
            if (counts != null) counts.applied++;
        }
        root.put("prefs", out);
        return Json.write(root);
    }

    /**
     * Read a settings file into the map the caller will apply, refusing anything the policy does
     * not allow - including keys an older version of the app wrote before they were excluded.
     * Returns the counts; the caller applies the map itself, so it controls when and how.
     */
    @SuppressWarnings("unchecked")
    public static Counts read(String json, String expectedAppId, Map<String, Object> into, ExportPolicy policy) {
        Map<String, Object> root = Json.parseObject(json);
        Object app = root.get("app");
        if (expectedAppId != null && !expectedAppId.equals(app))
            throw new IllegalArgumentException("not a " + expectedAppId + " file");
        Object ver = root.get("version");
        if (ver instanceof Number && ((Number) ver).intValue() > VERSION)
            throw new IllegalArgumentException("file version " + ver + " is newer than this app knows");

        Counts counts = new Counts();
        Object prefsObj = root.get("prefs");
        if (!(prefsObj instanceof Map)) return counts;
        for (Map.Entry<String, Object> e : ((Map<String, Object>) prefsObj).entrySet()) {
            String key = e.getKey();
            if (!(e.getValue() instanceof Map)) { counts.refusedValue++; continue; }
            Map<String, Object> o = (Map<String, Object>) e.getValue();
            Object t = o.get("t"), v = o.get("v");

            if (policy != null) {
                if (policy.classify(key) == ExportPolicy.BLOCK) { counts.refusedBlocked++; continue; }
                if (policy.classify(key) == ExportPolicy.UNKNOWN) { counts.refusedUnknown++; continue; }
                if (!policy.valueOk(key, v)) { counts.refusedValue++; continue; }
            }
            if ("b".equals(t) && v instanceof Boolean) into.put(key, v);
            else if ("i".equals(t) && v instanceof Number) into.put(key, ((Number) v).intValue());
            else if ("l".equals(t) && v instanceof Number) into.put(key, ((Number) v).longValue());
            else if ("s".equals(t) && v instanceof String) into.put(key, v);
            else { counts.refusedValue++; continue; }
            counts.applied++;
        }
        return counts;
    }

    /** The optional extras block: shortcuts, snippets, anything the user opted into separately. */
    @SuppressWarnings("unchecked")
    public static java.util.List<Object> readExtras(String json, String name) {
        Map<String, Object> root = Json.parseObject(json);
        Object ex = root.get("extras");
        if (!(ex instanceof Map)) return java.util.Collections.emptyList();
        Object v = ((Map<String, Object>) ex).get(name);
        return (v instanceof java.util.List) ? (java.util.List<Object>) v : java.util.Collections.emptyList();
    }

    /** Adds the extras block to a settings JSON built by write(). */
    @SuppressWarnings("unchecked")
    public static String withExtras(String settingsJson, Map<String, Object> extras) {
        Map<String, Object> root = Json.parseObject(settingsJson);
        if (extras != null && !extras.isEmpty()) root.put("extras", extras);
        return Json.write(root);
    }
}
