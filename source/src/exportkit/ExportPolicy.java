package exportkit;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * The allow-list rule, as a class you configure with your own keys.
 *
 * THE RULE: a settings file carries only the keys you name here. Everything else stays home,
 * including keys added in a future version. Never write an export as "every preference except a
 * few" - the few are the ones you remembered, and the next feature adds a key you did not.
 *
 * Two lists:
 *   allowed  - exact names that travel, plus any prefix you allow (e.g. "variant_" for per-language
 *              layout choices).
 *   blocked  - names that must never travel AND must be refused on import, because an older file
 *              from a previous version may still contain them. Import is a second front door.
 *
 * A third rule that is not a list: a value that points at a file on this phone never travels.
 * A path is useless on another phone and it names something private.
 */
public final class ExportPolicy {

    public static final int ALLOW = 1, BLOCK = 0, UNKNOWN = -1;

    private final Set<String> allowed;
    private final Set<String> blocked;
    private final Set<String> allowedPrefixes;

    public ExportPolicy(Set<String> allowed, Set<String> blocked, String... allowedPrefixes) {
        this.allowed = Collections.unmodifiableSet(new HashSet<>(allowed));
        this.blocked = Collections.unmodifiableSet(new HashSet<>(blocked));
        this.allowedPrefixes = Collections.unmodifiableSet(
                new HashSet<>(Arrays.asList(allowedPrefixes == null ? new String[0] : allowedPrefixes)));
    }

    public int classify(String key) {
        if (key == null) return UNKNOWN;
        if (blocked.contains(key)) return BLOCK;
        if (allowed.contains(key)) return ALLOW;
        for (String p : allowedPrefixes) if (key.startsWith(p)) return ALLOW;
        return UNKNOWN;
    }

    /** Override point: a subclass can add rules per key. The default blocks local file values. */
    public boolean valueOk(String key, Object value) {
        if (value instanceof String) {
            String s = (String) value;
            if (SecretFilter.looksLikeLocalPath(s)) return false;
            if (SecretFilter.looksSecret(s)) return false;
        }
        return true;
    }

    /** May this key, with this value, be written into an export? */
    public boolean exports(String key, Object value) {
        return classify(key) == ALLOW && valueOk(key, value);
    }

    /** May this key, with this value, be applied from an import? Same answer, on purpose. */
    public boolean accepts(String key, Object value) {
        return classify(key) == ALLOW && valueOk(key, value);
    }

    public boolean isBlocked(String key) { return blocked.contains(key); }
    public int allowedCount() { return allowed.size(); }
    public int blockedCount() { return blocked.size(); }
}
