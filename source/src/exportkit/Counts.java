package exportkit;

/** How many keys moved, and why the others did not. Counts only - never a key name or a value. */
public final class Counts {
    public int applied;
    public int refusedBlocked;      // a key on the blocked list, refused even from an old file
    public int refusedUnknown;      // a key nobody named: not allowed, so not carried
    public int refusedValue;        // allowed key, but the value was a path or looked like a secret

    public int refused() { return refusedBlocked + refusedUnknown + refusedValue; }

    @Override public String toString() {
        return "applied=" + applied + " refused=" + refused()
                + " (blocked=" + refusedBlocked + ", unknown=" + refusedUnknown + ", value=" + refusedValue + ")";
    }
}
