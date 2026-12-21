package com.instinct.nagham;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Pure-Java tag writer: MP3 (ID3v2), FLAC (Vorbis comments), MP4/M4A (iTunes ilst).
 * No Android imports here on purpose - the same code runs on the phone and on a plain JVM,
 * so the byte-level behaviour can be tested against real files.
 */
public class TagCodec {

    public static final String KIND_MP3 = "mp3";
    public static final String KIND_FLAC = "flac";
    public static final String KIND_M4A = "m4a";
    public static final String KIND_NONE = "none";

    private static final Charset LATIN1 = Charset.forName("ISO-8859-1");
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final Charset UTF16LE = Charset.forName("UTF-16LE");

    public static class Tags {
        public String title, artist, album, year;
        public byte[] cover;
        public String coverMime = "image/jpeg";
        public boolean hasCover;   // filled in by read()
    }

    /** Which container is this? magic first, file extension as the fallback. */
    public static String kindOf(byte[] b, String ext) {
        if (b != null && b.length >= 12) {
            if (b[0] == 'I' && b[1] == 'D' && b[2] == '3') return KIND_MP3;
            if ((b[0] & 0xFF) == 0xFF && (b[1] & 0xE0) == 0xE0) return KIND_MP3;
            if (b[0] == 'f' && b[1] == 'L' && b[2] == 'a' && b[3] == 'C') return KIND_FLAC;
            if (b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p') return KIND_M4A;
        }
        return byExt(ext);
    }

    private static String byExt(String ext) {
        if (ext == null) return KIND_NONE;
        String e = ext.toLowerCase(Locale.ROOT).trim();
        if (e.equals("mp3") || e.equals("mp2")) return KIND_MP3;
        if (e.equals("flac")) return KIND_FLAC;
        if (e.equals("m4a") || e.equals("m4b") || e.equals("mp4")) return KIND_M4A;
        return KIND_NONE;
    }

    public static byte[] write(byte[] src, String kind, Tags t) throws Exception {
        if (KIND_MP3.equals(kind)) return mp3(src, t);
        if (KIND_FLAC.equals(kind)) return flac(src, t);
        if (KIND_M4A.equals(kind)) return m4a(src, t);
        throw new UnsupportedOperationException("unsupported container");
    }

    // ======================= MP3 / ID3v2 =======================

    private static byte[] mp3(byte[] src, Tags t) throws Exception {
        int tagEnd = 0;
        int ver = 3;
        boolean v4 = false;
        List<byte[]> keep = new ArrayList<byte[]>();

        if (src.length > 10 && src[0] == 'I' && src[1] == 'D' && src[2] == '3') {
            ver = src[3] & 0xFF;
            v4 = (ver == 4);
            int flags = src[5] & 0xFF;
            int size = syncsafe(src, 6);
            tagEnd = 10 + size;
            if (v4 && (flags & 0x10) != 0) tagEnd += 10; // footer
            int end = Math.min(src.length, 10 + size);
            int p = 10;
            if ((flags & 0x40) != 0 && p + 4 <= end) { // extended header
                if (v4) p += syncsafe(src, p);
                else p += 4 + u32(src, p);
            }
            while (p + 6 <= end) {
                String id;
                int fsz;
                int hdr;
                if (ver == 2) {
                    id = new String(src, p, 3, LATIN1);
                    fsz = ((src[p + 3] & 0xFF) << 16) | ((src[p + 4] & 0xFF) << 8) | (src[p + 5] & 0xFF);
                    hdr = 6;
                } else {
                    id = new String(src, p, 4, LATIN1);
                    fsz = v4 ? syncsafe(src, p + 4) : u32(src, p + 4);
                    hdr = 10;
                }
                if (id.length() == 0 || id.charAt(0) == 0 || fsz <= 0 || p + hdr + fsz > end) break;
                if (ver != 2 && !isReplaced(id) && !(id.equals("APIC") && t.cover != null))
                    keep.add(copy(src, p, hdr + fsz));
                p += hdr + fsz;
            }
        }
        if (tagEnd > src.length) tagEnd = src.length;

        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (int i = 0; i < keep.size(); i++) body.write(keep.get(i));

        if (t.title != null && !t.title.isEmpty()) body.write(textFrame(v4 ? "TIT2" : "TIT2", t.title, v4));
        if (t.artist != null && !t.artist.isEmpty()) body.write(textFrame("TPE1", t.artist, v4));
        if (t.album != null && !t.album.isEmpty()) body.write(textFrame("TALB", t.album, v4));
        if (t.year != null && !t.year.isEmpty()) body.write(textFrame(v4 ? "TDRC" : "TYER", t.year, v4));
        if (t.cover != null && t.cover.length > 0) body.write(apicFrame(t, v4));

        int pad = 1024;                       // room for later edits without growing the file
        int size = body.size() + pad;
        byte[] out = new byte[10 + size + (src.length - tagEnd)];
        out[0] = 'I'; out[1] = 'D'; out[2] = '3';
        out[3] = (byte) (v4 ? 4 : 3); out[4] = 0; out[5] = 0;
        byte[] ss = syncsafeBytes(size);
        System.arraycopy(ss, 0, out, 6, 4);
        byte[] bd = body.toByteArray();
        System.arraycopy(bd, 0, out, 10, bd.length);
        System.arraycopy(src, tagEnd, out, 10 + size, src.length - tagEnd);
        return out;
    }

    private static boolean isReplaced(String id) {
        return id.equals("TIT2") || id.equals("TPE1") || id.equals("TALB") || id.equals("TYER")
                || id.equals("TDRC") || id.equals("TDAT") || id.equals("TIME");
    }

    private static byte[] textFrame(String id, String value, boolean v4) throws Exception {
        byte[] data;
        if (v4) {
            byte[] u = value.getBytes(UTF8);
            data = new byte[1 + u.length];
            data[0] = 3;                                   // UTF-8
            System.arraycopy(u, 0, data, 1, u.length);
        } else {
            byte[] u = value.getBytes(UTF16LE);
            data = new byte[1 + 2 + u.length + 2];
            data[0] = 1;                                   // UTF-16 with BOM
            data[1] = (byte) 0xFF; data[2] = (byte) 0xFE;
            System.arraycopy(u, 0, data, 3, u.length);
            // trailing 00 00 terminator is already zero
        }
        return frame(id, data, v4);
    }

    private static byte[] apicFrame(Tags t, boolean v4) throws Exception {
        byte[] mime = (t.coverMime == null ? "image/jpeg" : t.coverMime).getBytes(LATIN1);
        ByteArrayOutputStream d = new ByteArrayOutputStream();
        d.write(0);                                        // ISO-8859-1 for mime/description
        d.write(mime); d.write(0);
        d.write(3);                                        // front cover
        d.write(0);                                        // empty description
        d.write(t.cover);
        return frame("APIC", d.toByteArray(), v4);
    }

    private static byte[] frame(String id, byte[] data, boolean v4) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(id.getBytes(LATIN1));
        if (v4) o.write(syncsafeBytes(data.length));
        else { o.write((data.length >>> 24) & 0xFF); o.write((data.length >>> 16) & 0xFF);
               o.write((data.length >>> 8) & 0xFF); o.write(data.length & 0xFF); }
        o.write(0); o.write(0);                            // flags
        o.write(data);
        return o.toByteArray();
    }

    // ======================= FLAC / Vorbis comments =======================

    private static byte[] flac(byte[] src, Tags t) throws Exception {
        int p = 4;
        List<byte[]> blocks = new ArrayList<byte[]>();
        while (p + 4 <= src.length) {
            int h = src[p] & 0xFF;
            boolean last = (h & 0x80) != 0;
            int type = h & 0x7F;
            int len = ((src[p + 1] & 0xFF) << 16) | ((src[p + 2] & 0xFF) << 8) | (src[p + 3] & 0xFF);
            if (p + 4 + len > src.length) break;
            if (type != 4 && !(type == 6 && t.cover != null)) blocks.add(copy(src, p, 4 + len));
            p += 4 + len;
            if (last) break;
        }
        if (blocks.isEmpty()) throw new Exception("no flac metadata");
        int audioOff = p;

        List<byte[]> outBlocks = new ArrayList<byte[]>();
        outBlocks.add(blocks.get(0));                       // STREAMINFO must stay first
        outBlocks.add(vorbisComment(t));
        if (t.cover != null && t.cover.length > 0) outBlocks.add(flacPicture(t));
        for (int i = 1; i < blocks.size(); i++) outBlocks.add(blocks.get(i));

        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        bo.write(new byte[]{'f', 'L', 'a', 'C'});
        for (int i = 0; i < outBlocks.size(); i++) {
            byte[] b = outBlocks.get(i);
            int len = b.length - 4;
            bo.write((i == outBlocks.size() - 1 ? 0x80 : 0) | (b[0] & 0x7F));
            bo.write((len >>> 16) & 0xFF); bo.write((len >>> 8) & 0xFF); bo.write(len & 0xFF);
            bo.write(b, 4, b.length - 4);
        }
        byte[] head = bo.toByteArray();
        byte[] out = new byte[head.length + src.length - audioOff];
        System.arraycopy(head, 0, out, 0, head.length);
        System.arraycopy(src, audioOff, out, head.length, src.length - audioOff);
        return out;
    }

    private static byte[] vorbisComment(Tags t) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] vendor = "nagham".getBytes(UTF8);
        le32(b, vendor.length); b.write(vendor);
        List<String> items = new ArrayList<String>();
        if (t.title != null && !t.title.isEmpty()) items.add("TITLE=" + t.title);
        if (t.artist != null && !t.artist.isEmpty()) items.add("ARTIST=" + t.artist);
        if (t.album != null && !t.album.isEmpty()) items.add("ALBUM=" + t.album);
        if (t.year != null && !t.year.isEmpty()) items.add("DATE=" + t.year);
        le32(b, items.size());
        for (int i = 0; i < items.size(); i++) {
            byte[] u = items.get(i).getBytes(UTF8);
            le32(b, u.length);
            b.write(u);
        }
        byte[] data = b.toByteArray();
        byte[] blk = new byte[4 + data.length];
        blk[0] = 4;                                         // VORBIS_COMMENT
        System.arraycopy(data, 0, blk, 4, data.length);
        return blk;
    }

    private static byte[] flacPicture(Tags t) throws Exception {
        byte[] mime = (t.coverMime == null ? "image/jpeg" : t.coverMime).getBytes(LATIN1);
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        be32(b, 3);                                         // front cover
        be32(b, mime.length); b.write(mime);
        be32(b, 0);                                         // no description
        be32(b, 0); be32(b, 0); be32(b, 0); be32(b, 0);      // width/height/depth/colors unknown
        be32(b, t.cover.length); b.write(t.cover);
        byte[] data = b.toByteArray();
        byte[] blk = new byte[4 + data.length];
        blk[0] = 6;                                         // PICTURE
        System.arraycopy(data, 0, blk, 4, data.length);
        return blk;
    }

    // ======================= MP4 / M4A / iTunes ilst =======================

    private static class Atom {
        String type; int off; int size;
        Atom(String t, int o, int s) { type = t; off = o; size = s; }
    }

    private static byte[] m4a(byte[] src, Tags t) throws Exception {
        int p = 0, moovOff = -1, moovSize = 0, mdatOff = -1;
        while (p + 8 <= src.length) {
            long size = u32(src, p) & 0xFFFFFFFFL;
            String type = new String(src, p + 4, 4, LATIN1);
            int hdr = 8;
            if (size == 1) { size = ((long) u32(src, p + 8) << 32) | (u32(src, p + 12) & 0xFFFFFFFFL); hdr = 16; }
            else if (size == 0) size = src.length - p;
            if (size < 8 || p + size > src.length) break;
            if ("moov".equals(type)) { moovOff = p; moovSize = (int) size; }
            if ("mdat".equals(type) && mdatOff < 0) mdatOff = p;
            p += size;
        }
        if (moovOff < 0) throw new Exception("no moov atom");

        List<Atom> moovKids = children(src, moovOff + 8, moovOff + moovSize);

        // udta -> meta -> ilst
        Atom udta = find(moovKids, "udta");
        List<Atom> udtaKids = new ArrayList<Atom>();
        if (udta != null) udtaKids = children(src, udta.off + 8, udta.off + udta.size);
        Atom meta = find(udtaKids, "meta");
        List<Atom> metaKids = new ArrayList<Atom>();
        if (meta != null) metaKids = children(src, meta.off + 12, meta.off + meta.size);
        Atom ilst = find(metaKids, "ilst");
        List<Atom> ilstItems = new ArrayList<Atom>();
        if (ilst != null) ilstItems = children(src, ilst.off + 8, ilst.off + ilst.size);

        ByteArrayOutputStream ilstBody = new ByteArrayOutputStream();
        for (int i = 0; i < ilstItems.size(); i++) {
            Atom it = ilstItems.get(i);
            if (!isReplacedItem(it.type) && !(it.type.equals("covr") && t.cover != null))
                ilstBody.write(copy(src, it.off, it.size));
        }
        if (t.title != null && !t.title.isEmpty()) ilstBody.write(metaText("\u00A9nam", t.title));
        if (t.artist != null && !t.artist.isEmpty()) ilstBody.write(metaText("\u00A9ART", t.artist));
        if (t.album != null && !t.album.isEmpty()) ilstBody.write(metaText("\u00A9alb", t.album));
        if (t.year != null && !t.year.isEmpty()) ilstBody.write(metaText("\u00A9day", t.year));
        if (t.cover != null && t.cover.length > 0) ilstBody.write(metaCover(t));
        byte[] newIlst = atomBytes("ilst", ilstBody.toByteArray());

        // rebuild meta, keeping its handler and anything else it holds
        ByteArrayOutputStream metaBody = new ByteArrayOutputStream();
        boolean hasHdlr = false;
        for (int i = 0; i < metaKids.size(); i++) {
            Atom k = metaKids.get(i);
            if ("ilst".equals(k.type)) continue;
            if ("hdlr".equals(k.type)) hasHdlr = true;
            metaBody.write(copy(src, k.off, k.size));
        }
        if (!hasHdlr) metaBody.write(itunesHdlr());
        metaBody.write(newIlst);
        byte[] newMeta = atomBytes("meta", concat(new byte[]{0, 0, 0, 0}, metaBody.toByteArray()));

        // rebuild udta
        ByteArrayOutputStream udtaBody = new ByteArrayOutputStream();
        for (int i = 0; i < udtaKids.size(); i++) {
            Atom k = udtaKids.get(i);
            if ("meta".equals(k.type)) continue;
            udtaBody.write(copy(src, k.off, k.size));
        }
        udtaBody.write(newMeta);
        byte[] newUdta = atomBytes("udta", udtaBody.toByteArray());

        // rebuild moov
        ByteArrayOutputStream moovBody = new ByteArrayOutputStream();
        for (int i = 0; i < moovKids.size(); i++) {
            Atom k = moovKids.get(i);
            if ("udta".equals(k.type)) continue;
            moovBody.write(copy(src, k.off, k.size));
        }
        moovBody.write(newUdta);
        byte[] newMoov = atomBytes("moov", moovBody.toByteArray());

        // if the moov grew and the audio sits after it, every chunk offset moved
        int delta = newMoov.length - moovSize;
        if (delta != 0 && mdatOff > moovOff) patchChunkOffsets(newMoov, 8, newMoov.length, delta);

        byte[] out = new byte[src.length + delta];
        System.arraycopy(src, 0, out, 0, moovOff);
        System.arraycopy(newMoov, 0, out, moovOff, newMoov.length);
        System.arraycopy(src, moovOff + moovSize, out, moovOff + newMoov.length, src.length - moovOff - moovSize);
        return out;
    }

    private static boolean isReplacedItem(String type) {
        return type.equals("\u00A9nam") || type.equals("\u00A9ART") || type.equals("\u00A9alb")
                || type.equals("\u00A9day");
    }

    private static List<Atom> children(byte[] b, int start, int end) {
        List<Atom> out = new ArrayList<Atom>();
        int p = start;
        while (p + 8 <= end) {
            long size = u32(b, p) & 0xFFFFFFFFL;
            int hdr = 8;
            if (size == 1) { if (p + 16 > end) break; size = ((long) u32(b, p + 8) << 32) | (u32(b, p + 12) & 0xFFFFFFFFL); hdr = 16; }
            else if (size == 0) size = end - p;
            if (size < 8 || p + size > end) break;
            out.add(new Atom(new String(b, p + 4, 4, LATIN1), p, (int) size));
            p += size;
        }
        return out;
    }

    private static Atom find(List<Atom> list, String type) {
        for (int i = 0; i < list.size(); i++) if (list.get(i).type.equals(type)) return list.get(i);
        return null;
    }

    private static void patchChunkOffsets(byte[] moov, int start, int end, int delta) {
        List<Atom> kids = children(moov, start, end);
        for (int i = 0; i < kids.size(); i++) {
            Atom a = kids.get(i);
            if ("stco".equals(a.type)) {
                int count = u32(moov, a.off + 12);
                for (int k = 0; k < count; k++) {
                    int o = a.off + 16 + k * 4;
                    if (o + 4 > a.off + a.size) break;
                    long v = (u32(moov, o) & 0xFFFFFFFFL) + delta;
                    put32(moov, o, (int) v);
                }
            } else if ("co64".equals(a.type)) {
                int count = u32(moov, a.off + 12);
                for (int k = 0; k < count; k++) {
                    int o = a.off + 16 + k * 8;
                    if (o + 8 > a.off + a.size) break;
                    long v = (((long) u32(moov, o)) << 32 | (u32(moov, o + 4) & 0xFFFFFFFFL)) + delta;
                    put32(moov, o, (int) (v >>> 32));
                    put32(moov, o + 4, (int) v);
                }
            } else if (a.size > 8) {
                patchChunkOffsets(moov, a.off + 8, a.off + a.size, delta);
            }
        }
    }

    private static byte[] metaText(String key, String value) throws Exception {
        byte[] u = value.getBytes(UTF8);
        byte[] data = new byte[8 + u.length];
        put32(data, 0, 1);                                  // type 1 = UTF-8
        put32(data, 4, 0);                                  // locale
        System.arraycopy(u, 0, data, 8, u.length);
        return atomBytes(key, atomBytes("data", data));
    }

    private static byte[] metaCover(Tags t) throws Exception {
        boolean png = t.coverMime != null && t.coverMime.toLowerCase(Locale.ROOT).contains("png");
        byte[] data = new byte[8 + t.cover.length];
        put32(data, 0, png ? 14 : 13);                      // 13 = JPEG, 14 = PNG
        put32(data, 4, 0);
        System.arraycopy(t.cover, 0, data, 8, t.cover.length);
        return atomBytes("covr", atomBytes("data", data));
    }

    private static byte[] itunesHdlr() throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(new byte[8]);                               // version/flags + pre_defined
        b.write("mdir".getBytes(LATIN1));
        b.write("appl".getBytes(LATIN1));
        b.write(new byte[9]);                               // reserved + empty name
        return atomBytes("hdlr", b.toByteArray());
    }

    private static byte[] atomBytes(String type, byte[] body) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        int size = 8 + body.length;
        o.write((size >>> 24) & 0xFF); o.write((size >>> 16) & 0xFF);
        o.write((size >>> 8) & 0xFF); o.write(size & 0xFF);
        o.write(type.getBytes(LATIN1));
        o.write(body);
        return o.toByteArray();
    }

    // ======================= reading back (used to verify a write) =======================

    public static Tags read(byte[] b, String kind) {
        try {
            if (b == null || b.length < 16) return null;
            if (KIND_MP3.equals(kind)) return readMp3(b);
            if (KIND_FLAC.equals(kind)) return readFlac(b);
            if (KIND_M4A.equals(kind)) return readM4a(b);
        } catch (Throwable t) { }
        return null;
    }

    private static Tags readMp3(byte[] b) {
        Tags t = new Tags();
        boolean any = false;
        if (b.length > 10 && b[0] == 'I' && b[1] == 'D' && b[2] == '3') {
            int ver = b[3] & 0xFF;
            boolean v4 = ver == 4;
            int flags = b[5] & 0xFF;
            int size = syncsafe(b, 6);
            int end = Math.min(b.length, 10 + size);
            int p = 10;
            if ((flags & 0x40) != 0 && p + 4 <= end) {
                if (v4) p += syncsafe(b, p);
                else p += 4 + u32(b, p);
            }
            while (p + 6 <= end) {
                String id; int fsz; int hdr;
                if (ver == 2) {
                    id = new String(b, p, 3, LATIN1);
                    fsz = ((b[p + 3] & 0xFF) << 16) | ((b[p + 4] & 0xFF) << 8) | (b[p + 5] & 0xFF);
                    hdr = 6;
                } else {
                    id = new String(b, p, 4, LATIN1);
                    fsz = v4 ? syncsafe(b, p + 4) : u32(b, p + 4);
                    hdr = 10;
                }
                if (id.length() == 0 || id.charAt(0) == 0 || fsz <= 0 || p + hdr + fsz > end) break;
                if (id.equals("TIT2") || id.equals("TT2")) { t.title = decodeText(b, p + hdr, fsz); any = true; }
                else if (id.equals("TPE1") || id.equals("TP1")) { t.artist = decodeText(b, p + hdr, fsz); any = true; }
                else if (id.equals("TALB") || id.equals("TAL")) { t.album = decodeText(b, p + hdr, fsz); any = true; }
                else if (id.equals("TYER") || id.equals("TYE") || id.equals("TDRC")) { t.year = decodeText(b, p + hdr, fsz); any = true; }
                else if (id.equals("APIC") || id.equals("PIC")) { t.hasCover = true; any = true; }
                p += hdr + fsz;
            }
        }
        if (!any && b.length > 128
                && b[b.length - 128] == 'T' && b[b.length - 127] == 'A' && b[b.length - 126] == 'G') {
            t.title = latinTrim(b, b.length - 125, 30);
            t.artist = latinTrim(b, b.length - 95, 30);
            t.album = latinTrim(b, b.length - 65, 30);
            t.year = latinTrim(b, b.length - 35, 4);
        }
        return t;
    }

    private static String latinTrim(byte[] b, int off, int len) {
        if (off < 0 || off + len > b.length) return null;
        return trimNul(new String(b, off, len, LATIN1));
    }

    private static String decodeText(byte[] b, int off, int len) {
        if (len <= 0 || off + len > b.length) return null;
        int enc = b[off] & 0xFF;
        int s = off + 1, e = off + len;
        try {
            if (enc == 1) {
                if (s + 1 < e && (b[s] & 0xFF) == 0xFF && (b[s + 1] & 0xFF) == 0xFE)
                    return trimNul(new String(b, s + 2, e - s - 2, UTF16LE));
                if (s + 1 < e && (b[s] & 0xFF) == 0xFE && (b[s + 1] & 0xFF) == 0xFF)
                    return trimNul(new String(b, s + 2, e - s - 2, Charset.forName("UTF-16BE")));
                return trimNul(new String(b, s, e - s, UTF16LE));
            }
            if (enc == 2) return trimNul(new String(b, s, e - s, Charset.forName("UTF-16BE")));
            if (enc == 3) return trimNul(new String(b, s, e - s, UTF8));
            return trimNul(new String(b, s, e - s, LATIN1));
        } catch (Throwable t) { return null; }
    }

    private static String trimNul(String s) {
        if (s == null) return null;
        int i = s.indexOf('\u0000');
        if (i >= 0) s = s.substring(0, i);
        return s;
    }

    private static Tags readFlac(byte[] b) {
        Tags t = new Tags();
        int p = 4;
        while (p + 4 <= b.length) {
            int h = b[p] & 0xFF;
            boolean last = (h & 0x80) != 0;
            int type = h & 0x7F;
            int len = ((b[p + 1] & 0xFF) << 16) | ((b[p + 2] & 0xFF) << 8) | (b[p + 3] & 0xFF);
            if (p + 4 + len > b.length) break;
            int blockEnd = p + 4 + len;
            if (type == 4) {
                int q = p + 4;
                int vend = le32(b, q); q += 4 + vend;
                if (q + 4 <= blockEnd) {
                    int count = le32(b, q); q += 4;
                    for (int i = 0; i < count && q + 4 <= blockEnd; i++) {
                        int ilen = le32(b, q); q += 4;
                        if (ilen < 0 || q + ilen > blockEnd) break;
                        String kv = new String(b, q, ilen, UTF8);
                        q += ilen;
                        int eq = kv.indexOf('=');
                        if (eq <= 0) continue;
                        String k = kv.substring(0, eq).toUpperCase(Locale.ROOT);
                        String v = kv.substring(eq + 1);
                        if (k.equals("TITLE")) t.title = v;
                        else if (k.equals("ARTIST")) t.artist = v;
                        else if (k.equals("ALBUM")) t.album = v;
                        else if (k.equals("DATE") || k.equals("YEAR")) t.year = v;
                    }
                }
            } else if (type == 6) {
                t.hasCover = true;
            }
            p = blockEnd;
            if (last) break;
        }
        return t;
    }

    private static Tags readM4a(byte[] b) {
        Tags t = new Tags();
        int p = 0, moovOff = -1, moovSize = 0;
        while (p + 8 <= b.length) {
            long size = u32(b, p) & 0xFFFFFFFFL;
            String type = new String(b, p + 4, 4, LATIN1);
            int hdr = 8;
            if (size == 1) { size = ((long) u32(b, p + 8) << 32) | (u32(b, p + 12) & 0xFFFFFFFFL); hdr = 16; }
            else if (size == 0) size = b.length - p;
            if (size < 8 || p + size > b.length) break;
            if ("moov".equals(type)) { moovOff = p; moovSize = (int) size; }
            p += size;
        }
        if (moovOff < 0) return t;
        List<Atom> kids = children(b, moovOff + 8, moovOff + moovSize);
        Atom udta = find(kids, "udta");
        if (udta == null) return t;
        Atom meta = find(children(b, udta.off + 8, udta.off + udta.size), "meta");
        if (meta == null) return t;
        Atom ilst = find(children(b, meta.off + 12, meta.off + meta.size), "ilst");
        if (ilst == null) return t;
        List<Atom> items = children(b, ilst.off + 8, ilst.off + ilst.size);
        for (int i = 0; i < items.size(); i++) {
            Atom it = items.get(i);
            if (it.type.equals("covr")) { t.hasCover = true; continue; }
            String field = null;
            if (it.type.equals("\u00A9nam")) field = "t";
            else if (it.type.equals("\u00A9ART")) field = "a";
            else if (it.type.equals("\u00A9alb")) field = "l";
            else if (it.type.equals("\u00A9day")) field = "y";
            if (field == null) continue;
            Atom d = find(children(b, it.off + 8, it.off + it.size), "data");
            if (d == null || d.size <= 16) continue;
            int typ = u32(b, d.off + 8);
            String v = null;
            if (typ == 1) v = new String(b, d.off + 16, d.size - 16, UTF8);
            else if (typ == 2) v = new String(b, d.off + 16, d.size - 16, Charset.forName("UTF-16BE"));
            if (v == null) continue;
            if (field.equals("t")) t.title = v;
            else if (field.equals("a")) t.artist = v;
            else if (field.equals("l")) t.album = v;
            else t.year = v;
        }
        return t;
    }

    // ======================= payload fingerprint + verify =======================

    /** Hash of the audio payload only (tags excluded) - proves the write did not touch the music. */
    public static String payloadHash(byte[] b, String kind) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            if (KIND_MP3.equals(kind)) {
                int s = id3End(b);
                md.update(b, s, b.length - s);
            } else if (KIND_FLAC.equals(kind)) {
                int s = flacAudioStart(b);
                md.update(b, s, b.length - s);
            } else if (KIND_M4A.equals(kind)) {
                int p = 0;
                while (p + 8 <= b.length) {
                    long size = u32(b, p) & 0xFFFFFFFFL;
                    String type = new String(b, p + 4, 4, LATIN1);
                    int hdr = 8;
                    if (size == 1) { size = ((long) u32(b, p + 8) << 32) | (u32(b, p + 12) & 0xFFFFFFFFL); hdr = 16; }
                    else if (size == 0) size = b.length - p;
                    if (size < 8 || p + size > b.length) break;
                    if ("mdat".equals(type)) md.update(b, p + hdr, (int) size - hdr);
                    p += size;
                }
            } else return null;
            byte[] d = md.digest();
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < d.length; i++) sb.append(HEX[(d[i] >> 4) & 0xF]).append(HEX[d[i] & 0xF]);
            return sb.toString();
        } catch (Throwable t) { return null; }
    }

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private static int id3End(byte[] b) {
        if (b.length > 10 && b[0] == 'I' && b[1] == 'D' && b[2] == '3') {
            int size = syncsafe(b, 6);
            int end = 10 + size;
            if ((b[3] & 0xFF) == 4 && (b[5] & 0x10) != 0) end += 10;
            return Math.min(end, b.length);
        }
        return 0;
    }

    private static int flacAudioStart(byte[] b) {
        int p = 4;
        while (p + 4 <= b.length) {
            int h = b[p] & 0xFF;
            int len = ((b[p + 1] & 0xFF) << 16) | ((b[p + 2] & 0xFF) << 8) | (b[p + 3] & 0xFF);
            p += 4 + len;
            if ((h & 0x80) != 0) break;
        }
        return Math.min(p, b.length);
    }

    private static int le32(byte[] b, int o) {
        if (o + 4 > b.length) return 0;
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }

    /**
     * Checks a freshly built file against the original: same audio payload, sane size,
     * and the tags read back exactly as requested.
     * Returns null when everything is fine, or a short reason when it is not.
     */
    public static String verify(String kind, byte[] src, byte[] out, Tags want) {
        if (out == null || out.length < 16) return "الملف الجديد فاضي";
        long diff = Math.abs((long) out.length - (long) src.length);
        long cap = 8L * 1024L * 1024L + (want.cover != null ? want.cover.length : 0L);
        if (diff > cap) return "حجم الملف اتغير بشكل غريب";
        String a = payloadHash(src, kind);
        String b = payloadHash(out, kind);
        if (a == null || b == null) return "مش قادر أحسب بصمة الصوت";
        if (!a.equals(b)) return "الصوت نفسه اتغير";
        Tags got = read(out, kind);
        if (got == null) return "مش قادر أقرا التاجات بعد الكتابة";
        if (!same(want.title, got.title)) return "اسم الأغنية مش زي اللي اتطلب";
        if (!same(want.artist, got.artist)) return "الفنان مش زي اللي اتطلب";
        if (!same(want.album, got.album)) return "الألبوم مش زي اللي اتطلب";
        if (!same(want.year, got.year)) return "السنة مش زي اللي اتطلب";
        if (want.cover != null && !got.hasCover) return "الغلاف مش موجود في الملف";
        if (want.cover == null) {
            Tags before = read(src, kind);
            if (before != null && before.hasCover && !got.hasCover) return "الغلاف القديم ضاع";
        }
        return null;
    }

    private static boolean same(String want, String got) {
        if (want == null || want.isEmpty()) return true;
        return want.equals(got);
    }

    // ======================= small helpers =======================

    private static int syncsafe(byte[] b, int o) {
        return ((b[o] & 0x7F) << 21) | ((b[o + 1] & 0x7F) << 14) | ((b[o + 2] & 0x7F) << 7) | (b[o + 3] & 0x7F);
    }

    private static byte[] syncsafeBytes(int n) {
        return new byte[]{(byte) ((n >>> 21) & 0x7F), (byte) ((n >>> 14) & 0x7F),
                (byte) ((n >>> 7) & 0x7F), (byte) (n & 0x7F)};
    }

    private static int u32(byte[] b, int o) {
        if (o + 4 > b.length) return 0;
        return ((b[o] & 0xFF) << 24) | ((b[o + 1] & 0xFF) << 16) | ((b[o + 2] & 0xFF) << 8) | (b[o + 3] & 0xFF);
    }

    private static void put32(byte[] b, int o, int v) {
        b[o] = (byte) (v >>> 24); b[o + 1] = (byte) (v >>> 16); b[o + 2] = (byte) (v >>> 8); b[o + 3] = (byte) v;
    }

    private static void le32(ByteArrayOutputStream o, int v) {
        o.write(v & 0xFF); o.write((v >>> 8) & 0xFF); o.write((v >>> 16) & 0xFF); o.write((v >>> 24) & 0xFF);
    }

    private static void be32(ByteArrayOutputStream o, int v) {
        o.write((v >>> 24) & 0xFF); o.write((v >>> 16) & 0xFF); o.write((v >>> 8) & 0xFF); o.write(v & 0xFF);
    }

    private static byte[] copy(byte[] src, int off, int len) {
        byte[] out = new byte[len];
        System.arraycopy(src, off, out, 0, len);
        return out;
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
}
