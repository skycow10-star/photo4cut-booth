package kr.photo4cut.booth;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 와이파이 프린터에 인쇄 창 없이 바로 보내기 위한 아주 작은 IPP(인터넷 인쇄 규약) 도구.
 * 엡손 L8160처럼 AirPrint/Mopria를 지원하는 프린터는 http://프린터IP:631/ipp/print 로 받는다.
 */
final class Ipp {
    private Ipp() { }

    static final int OP_PRINT_JOB = 0x0002;
    static final int OP_GET_PRINTER_ATTRIBUTES = 0x000B;

    // 값 종류(tag)
    static final int T_OPERATION = 0x01, T_JOB = 0x02, T_END = 0x03;
    static final int V_INTEGER = 0x21, V_BOOLEAN = 0x22, V_ENUM = 0x23;
    static final int V_BEGIN_COL = 0x34, V_END_COL = 0x37, V_MEMBER = 0x4A;
    static final int V_NAME = 0x42, V_KEYWORD = 0x44, V_URI = 0x45, V_CHARSET = 0x47, V_LANG = 0x48, V_MIME = 0x49;

    static int reqId = 1;

    /** IPP 요청 몸통을 만드는 도구 */
    static final class W {
        final ByteArrayOutputStream b = new ByteArrayOutputStream();
        final DataOutputStream d = new DataOutputStream(b);

        W(int op, String printerUri) throws IOException {
            d.writeByte(2); d.writeByte(0);          // IPP 2.0
            d.writeShort(op);
            d.writeInt(reqId++);
            tag(T_OPERATION);
            str(V_CHARSET, "attributes-charset", "utf-8");
            str(V_LANG, "attributes-natural-language", "en");
            str(V_URI, "printer-uri", printerUri);
        }

        void tag(int t) throws IOException { d.writeByte(t); }

        void attr(int tag, String name, byte[] val) throws IOException {
            byte[] n = name.getBytes(StandardCharsets.UTF_8);
            d.writeByte(tag);
            d.writeShort(n.length); d.write(n);
            d.writeShort(val.length); d.write(val);
        }

        void str(int tag, String name, String v) throws IOException { attr(tag, name, v.getBytes(StandardCharsets.UTF_8)); }

        void num(int tag, String name, int v) throws IOException {
            attr(tag, name, new byte[]{(byte) (v >> 24), (byte) (v >> 16), (byte) (v >> 8), (byte) v});
        }

        void begCol(String name) throws IOException { attr(V_BEGIN_COL, name, new byte[0]); }
        void member(String m) throws IOException { attr(V_MEMBER, "", m.getBytes(StandardCharsets.UTF_8)); }
        void endCol() throws IOException { attr(V_END_COL, "", new byte[0]); }

        byte[] done(byte[] document) throws IOException {
            tag(T_END);
            if (document != null) d.write(document);
            d.flush();
            return b.toByteArray();
        }
    }

    /** 응답: 상태 번호 + (컬렉션을 뺀) 속성 값들 */
    static final class Resp {
        int status;
        final Map<String, List<Object>> a = new HashMap<>();

        boolean ok() { return status >= 0 && status < 0x0100; }

        List<String> strs(String k) {
            List<String> out = new ArrayList<>();
            List<Object> l = a.get(k);
            if (l != null) for (Object o : l) if (o instanceof String) out.add((String) o);
            return out;
        }

        List<Integer> ints(String k) {
            List<Integer> out = new ArrayList<>();
            List<Object> l = a.get(k);
            if (l != null) for (Object o : l) if (o instanceof Integer) out.add((Integer) o);
            return out;
        }

        String first(String k) {
            List<String> l = strs(k);
            return l.isEmpty() ? "" : l.get(0);
        }
    }

    static Resp parse(byte[] r) throws IOException {
        Resp out = new Resp();
        DataInputStream in = new DataInputStream(new java.io.ByteArrayInputStream(r));
        in.readUnsignedShort();               // 버전
        out.status = in.readUnsignedShort();
        in.readInt();                         // 요청 번호
        String last = null;
        int depth = 0;
        while (in.available() > 0) {
            int tag = in.readUnsignedByte();
            if (tag == T_END) break;
            if (tag < 0x10) { last = null; continue; } // 묶음 구분
            int nl = in.readUnsignedShort();
            byte[] nb = new byte[nl]; in.readFully(nb);
            int vl = in.readUnsignedShort();
            byte[] vb = new byte[vl]; in.readFully(vb);
            String name = new String(nb, StandardCharsets.UTF_8);
            if (tag == V_BEGIN_COL) { if (depth == 0 && nl > 0) last = name; depth++; continue; }
            if (tag == V_END_COL) { depth = Math.max(0, depth - 1); continue; }
            if (depth > 0) continue;
            if (nl > 0) last = name;
            if (last == null) continue;
            Object v;
            if ((tag == V_INTEGER || tag == V_ENUM) && vl == 4) {
                v = ((vb[0] & 0xff) << 24) | ((vb[1] & 0xff) << 16) | ((vb[2] & 0xff) << 8) | (vb[3] & 0xff);
            } else if (tag == V_BOOLEAN && vl == 1) {
                v = vb[0] != 0;
            } else if (tag >= 0x40 && tag <= 0x4F) {
                v = new String(vb, StandardCharsets.UTF_8);
            } else {
                continue;
            }
            List<Object> l = out.a.get(last);
            if (l == null) { l = new ArrayList<>(); out.a.put(last, l); }
            l.add(v);
        }
        return out;
    }

    static byte[] post(String httpUrl, byte[] body) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(httpUrl).openConnection();
        try {
            c.setConnectTimeout(6000);
            c.setReadTimeout(90000);
            c.setDoOutput(true);
            c.setRequestMethod("POST");
            c.setRequestProperty("Content-Type", "application/ipp");
            c.setFixedLengthStreamingMode(body.length);
            try (OutputStream o = c.getOutputStream()) { o.write(body); }
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                return bo.toByteArray();
            }
        } finally {
            c.disconnect();
        }
    }

    /** http://1.2.3.4:631/ipp/print → ipp://1.2.3.4:631/ipp/print */
    static String ippUri(String httpUrl) {
        return httpUrl.startsWith("http://") ? "ipp://" + httpUrl.substring(7) : httpUrl;
    }

    static Resp getAttributes(String httpUrl) throws IOException {
        W w = new W(OP_GET_PRINTER_ATTRIBUTES, ippUri(httpUrl));
        w.str(V_NAME, "requesting-user-name", "booth");
        String[] want = {"printer-make-and-model", "printer-name", "printer-info", "document-format-supported",
                "media-type-supported", "print-scaling-supported", "print-quality-supported", "printer-state",
                "printer-state-reasons"};
        for (int i = 0; i < want.length; i++) w.str(V_KEYWORD, i == 0 ? "requested-attributes" : "", want[i]);
        return parse(post(httpUrl, w.done(null)));
    }

    /**
     * 사진 한 장 인쇄.
     * @param a4 true면 A4(여백 있음, 맞춰 줄이기), false면 4x6 테두리 없음
     */
    static Resp printJob(String httpUrl, byte[] doc, String format, boolean a4, Resp caps) throws IOException {
        W w = new W(OP_PRINT_JOB, ippUri(httpUrl));
        w.str(V_NAME, "requesting-user-name", "booth");
        w.str(V_NAME, "job-name", "photo4cut");
        w.str(V_MIME, "document-format", format);
        w.tag(T_JOB);
        w.num(V_INTEGER, "copies", 1);
        w.str(V_KEYWORD, "print-color-mode", "color");

        List<Integer> q = caps.ints("print-quality-supported");
        if (q.contains(5)) w.num(V_ENUM, "print-quality", 5);

        List<String> sc = caps.strs("print-scaling-supported");
        String scaling = a4 ? "fit" : "fill";
        if (sc.isEmpty() || sc.contains(scaling)) w.str(V_KEYWORD, "print-scaling", scaling);

        w.begCol("media-col");
        w.member("media-size");
        w.attr(V_BEGIN_COL, "", new byte[0]);
        w.member("x-dimension"); w.num(V_INTEGER, "", a4 ? 21000 : 10160);
        w.member("y-dimension"); w.num(V_INTEGER, "", a4 ? 29700 : 15240);
        w.endCol();
        if (!a4) {
            for (String m : new String[]{"media-top-margin", "media-bottom-margin", "media-left-margin", "media-right-margin"}) {
                w.member(m); w.num(V_INTEGER, "", 0);
            }
            List<String> mt = caps.strs("media-type-supported");
            String type = mt.contains("photographic-glossy") ? "photographic-glossy"
                    : mt.contains("photographic") ? "photographic" : null;
            if (type != null) { w.member("media-type"); w.str(V_KEYWORD, "", type); }
        }
        w.endCol();
        return parse(post(httpUrl, w.done(doc)));
    }
}
