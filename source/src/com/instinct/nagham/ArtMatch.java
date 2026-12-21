package com.instinct.nagham;

/**
 * Chooses which artist returned by the search is the one we want.
 *
 * Two different situations, and they need opposite rules:
 *  - query and candidates in the same script: the name decides, popularity breaks ties;
 *  - query Arabic, candidates Latin (or the other way round): the names cannot be compared
 *    at all, so the search engine's relevance plus the artist's size decides. This is what
 *    saves "كايروكي", where the exact-name duplicate has 79 followers and the real
 *    Cairokee has 470k.
 * Plain Java, no Android classes, so it can be tested off-device.
 */
public class ArtMatch {

    public static final double MIN_SCORE = 0.40;

    public static class Pick {
        public int index = -1;      // -1 = nothing good enough
        public double score;
        public String reason = "";
    }

    public static Pick pick(String query, String[] names, int[] fans) {
        Pick p = new Pick();
        if (query == null || names == null || names.length == 0) return p;
        String core = ArtNames.coreArtist(query);
        String q = ArtNames.normalize(core);
        if (q.length() < 2) { p.reason = "اسم قصير أوي"; return p; }

        boolean queryArabic = ArtNames.arabicLetters(core) >= 2;

        int best = -1;
        double bestScore = -1;
        double bestSim = 0;
        for (int i = 0; i < names.length; i++) {
            String n = names[i];
            if (n == null || n.trim().isEmpty()) continue;
            int f = fans != null && i < fans.length ? Math.max(0, fans[i]) : 0;
            boolean sameScript = (ArtNames.arabicLetters(n) >= 2) == queryArabic;

            if (queryArabic) {
                // Arabic query: names in another script cannot be compared at all, so the
                // search order plus the artist's size decides. Only the first few results
                // count, and a tiny account can never win over a real artist.
                if (i > 2 || f < 1000) continue;
                double pop = Math.min(1.0, Math.log10(1 + f) / 6.5);
                double sim = sameScript ? ArtNames.similarity(q, ArtNames.coreArtist(n)) : 0;
                double score = 0.25 * sim + 0.75 * pop;
                if (score > bestScore) { bestScore = score; best = i; bestSim = sim; }
            } else {
                // Latin query: the name must really match, popularity only breaks ties.
                double sim = sameScript ? ArtNames.similarity(q, ArtNames.coreArtist(n)) : 0;
                double pop = Math.min(1.0, Math.log10(1 + f) / 6.5);
                double score = 0.70 * sim + 0.30 * pop;
                if (score > bestScore) { bestScore = score; best = i; bestSim = sim; }
            }
        }
        if (best < 0) { p.reason = "مفيش نتايج كفاية"; return p; }
        p.index = best;
        p.score = bestScore;
        p.reason = queryArabic ? "بحث عربي + حجم الفنان" : "تشابه الاسم";
        if (!queryArabic && bestSim < 0.75) {
            p.index = -1;
            p.reason = "الاسم مش متطابق (" + String.format(java.util.Locale.US, "%.2f", bestSim) + ")";
            return p;
        }
        if (bestScore < MIN_SCORE) {
            p.index = -1;
            p.reason = "الثقة ضعيفة (" + String.format(java.util.Locale.US, "%.2f", bestScore) + ")";
        }
        return p;
    }
}
