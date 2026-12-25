package exportkit;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * What must never leave the phone inside an export.
 *
 * Two separate questions, kept apart on purpose:
 *
 *   1. SOURCE. Where did this item come from? Only answerable when the app captured a source
 *      itself (a content:// authority, a package name). If the source names a password manager, a
 *      bank, a wallet or an authenticator, the item is refused.
 *
 *   2. CONTENT. Does the text itself look like a credential? This works with no source at all.
 *
 * The clipboard limitation, written down so nobody re-learns it the hard way:
 *   Android's clipboard API does NOT tell you which app a clip came from. ClipboardManager only
 *   hands you the clip description and its items. So for clipboard entries the source check almost
 *   never fires, and everything rests on the content check. That is why the content check must be
 *   biased towards throwing things away: a missed export is a small loss, an exported password is
 *   not. Never "improve" this by keeping entries you are unsure about.
 *
 * This class has no Android import, so it is tested off-device.
 */
public final class SecretFilter {

    /** Names of apps we never copy a clipboard entry from, when a source happens to be knowable. */
    private static final String[] BLOCKED_SOURCES = {
            "1password", "onepassword", "agilebits", "keepass", "password", "passwd", "lastpass",
            "bitwarden", "dashlane", "keepersecurity", "keeper", "nordpass", "enpass", "roboform",
            "protonpass", "authenticator", "authy", "microsoft.authenticator",
            "bank", "banking", "wallet", "paypal", "visa", "mastercard", "instapay", "fawry", "meeza",
            "nbe", "banquemisr", "qnb", "cib", "alexbank", "hsbc", "revolut", "wise", "stripe"
    };

    /** "password:", "api_key =", "bearer", "otp:" ... a label followed by a separator. */
    private static final Pattern KEYISH = Pattern.compile(
            "(?i)(api[_-]?key|apikey|secret|client[_-]?secret|token|access[_-]?token|refresh[_-]?token|"
                    + "password|passwd|pwd|bearer|authorization|private[_-]?key|session[_-]?id|otp|pin)\\s*[:=]");

    /** A JWT sitting at the start of the value. */
    private static final Pattern JWT = Pattern.compile("^eyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}");

    /** A pasted PEM block. */
    private static final Pattern PEM = Pattern.compile("-----BEGIN [A-Z ]+-----");

    /** Provider prefixes that are recognisable on their own: Stripe, GitHub, Slack, AWS, Google... */
    private static final Pattern KNOWN_PREFIX = Pattern.compile(
            "^(sk-|pk_live_|pk_test_|rk_live_|ghp_|gho_|ghs_|github_pat_|glpat-|xox[abps]-|AKIA|ASIA|AIza|ya29\\.|SG\\.|shpat_|npm_|dckr_|eyJ)");

    /** A signed URL that carries a token in its query string. */
    private static final Pattern URL_TOKEN = Pattern.compile(
            "(?i)[?&](token|key|api_key|apikey|access_token|sig|signature|auth|password)=");

    /** An IBAN. */
    private static final Pattern IBAN = Pattern.compile("^[A-Z]{2}\\d{2}[A-Z0-9]{10,30}$");

    /** Digits and separators, card length. Confirmed with the Luhn check below. */
    private static final Pattern CARDISH = Pattern.compile("^[0-9][0-9 -]{12,21}[0-9]$");

    /** One long token with no spaces. */
    private static final Pattern TOKENISH = Pattern.compile("^[A-Za-z0-9_\\-+/=.]{20,}$");

    /** A credential shape anywhere inside a line, for log lines rather than whole values. */
    private static final Pattern SECRET_ANY = Pattern.compile(
            "(?i)(eyJ[A-Za-z0-9_\\-]{6,}\\.[A-Za-z0-9_\\-]{6,}"
                    + "|bearer\\s+\\S{8,}"
                    + "|sk-[A-Za-z0-9_\\-]{8,}"
                    + "|gh[pous]_[A-Za-z0-9]{8,}"
                    + "|AKIA[0-9A-Z]{8,}"
                    + "|xox[abps]-[A-Za-z0-9\\-]{6,}"
                    + "|-----BEGIN )");

    /** True when a source is named and it is one we refuse to export from. */
    public static boolean blockedSource(String src) {
        if (src == null || src.trim().isEmpty()) return false;
        String s = src.toLowerCase(Locale.US);
        for (String b : BLOCKED_SOURCES) if (s.contains(b)) return true;
        return false;
    }

    /** True when the whole value looks like a credential, a key, a card number or a one-time code. */
    public static boolean looksSecret(String text) {
        if (text == null) return true;
        String t = text.trim();
        if (t.isEmpty()) return true;
        if (SECRET_ANY.matcher(t).find()) return true;   // a credential shape anywhere in the value
        if (PEM.matcher(t).find()) return true;
        if (JWT.matcher(t).find()) return true;
        if (KEYISH.matcher(t).find()) return true;
        if (KNOWN_PREFIX.matcher(t).find()) return true;
        if (URL_TOKEN.matcher(t).find()) return true;
        String compact = t.replace(" ", "").replace("-", "");
        if (CARDISH.matcher(t).matches() && luhn(compact)) return true;
        if (IBAN.matcher(compact).matches()) return true;
        if (t.matches("^\\d{4,8}$")) return true;                 // one-time codes
        if (TOKENISH.matcher(t).matches() && mixed(t)) return true; // long random-looking strings
        return false;
    }

    /** True when a credential shape appears anywhere inside a longer line (logs, messages). */
    public static boolean containsSecret(String line) {
        if (line == null) return false;
        if (SECRET_ANY.matcher(line).find()) return true;
        return line.indexOf('\n') < 0 && looksSecret(line);
    }

    /** A value that points at a file on this phone never travels. */
    public static boolean looksLikeLocalPath(String value) {
        if (value == null) return false;
        String v = value.trim().toLowerCase(Locale.US);
        return v.startsWith("file:") || v.startsWith("content:") || v.startsWith("android.resource:")
                || v.startsWith("/data/") || v.startsWith("/storage/") || v.startsWith("/sdcard/");
    }

    private static boolean mixed(String t) {
        boolean upper = false, lower = false, digit = false;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (Character.isUpperCase(c)) upper = true;
            else if (Character.isLowerCase(c)) lower = true;
            else if (Character.isDigit(c)) digit = true;
        }
        if (digit && (upper || lower)) return true;
        return t.length() >= 32 && !t.contains(" ");
    }

    private static boolean luhn(String digits) {
        int sum = 0;
        boolean alt = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            char c = digits.charAt(i);
            if (!Character.isDigit(c)) return false;
            int d = c - '0';
            if (alt) { d *= 2; if (d > 9) d -= 9; }
            sum += d;
            alt = !alt;
        }
        return digits.length() >= 13 && sum % 10 == 0;
    }

    private SecretFilter() { }
}
