package de.tubeplus.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.GZIPInputStream;

/**
 * Fragt die Stream-Adressen eines Videos über die interne YouTube-Schnittstelle (Innertube) ab –
 * mit Client-Kennungen, die direkte Stream-URLs liefern (gleiches Prinzip wie yt-dlp/NewPipe).
 */
final class YtExtractor {

    /** Ein herunterladbares Angebot (1 Datei oder Video+Audio zum Zusammenfügen). */
    static final class Option {
        String label;
        String videoUrl;   // null bei reinem Audio
        long videoSize;
        String audioUrl;   // null bei Video mit Ton (muxed)
        long audioSize;
        boolean audioOnly;
        String userAgent;
    }

    static final class Result {
        String title = "video";
        final List<Option> options = new ArrayList<>();
    }

    private static final class Client {
        final String name, version, ua, id;
        final JSONObject ctx;
        Client(String name, String version, String ua, String id, JSONObject ctx) {
            this.name = name; this.version = version; this.ua = ua; this.id = id; this.ctx = ctx;
        }
    }

    private static List<Client> clients() throws Exception {
        List<Client> list = new ArrayList<>();
        String vrVer = "1.65.10";
        String vrUa = "com.google.android.apps.youtube.vr.oculus/" + vrVer
                + " (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip";
        list.add(new Client("ANDROID_VR", vrVer, vrUa, "28", new JSONObject()
                .put("clientName", "ANDROID_VR").put("clientVersion", vrVer)
                .put("deviceMake", "Oculus").put("deviceModel", "Quest 3")
                .put("androidSdkVersion", 32).put("osName", "Android").put("osVersion", "12L")
                .put("userAgent", vrUa)));
        String anVer = "20.10.38";
        String anUa = "com.google.android.youtube/" + anVer + " (Linux; U; Android 11) gzip";
        list.add(new Client("ANDROID", anVer, anUa, "3", new JSONObject()
                .put("clientName", "ANDROID").put("clientVersion", anVer)
                .put("androidSdkVersion", 30).put("osName", "Android").put("osVersion", "11")
                .put("userAgent", anUa)));
        return list;
    }

    static Result fetch(String videoId, String visitorData) throws Exception {
        Exception last = null;
        for (Client c : clients()) {
            try {
                Result r = query(c, videoId, visitorData);
                if (!r.options.isEmpty()) return r;
                last = new Exception("Keine Formate gefunden");
            } catch (Exception e) {
                last = e;
            }
        }
        throw last != null ? last : new Exception("Unbekannter Fehler");
    }

    private static Result query(Client c, String videoId, String visitorData) throws Exception {
        JSONObject client = new JSONObject(c.ctx.toString()).put("hl", "de").put("gl", "DE");
        if (visitorData != null && !visitorData.isEmpty()) client.put("visitorData", visitorData);
        JSONObject body = new JSONObject()
                .put("context", new JSONObject().put("client", client))
                .put("videoId", videoId)
                .put("contentCheckOk", true)
                .put("racyCheckOk", true);

        HttpURLConnection con = (HttpURLConnection) new URL(
                "https://www.youtube.com/youtubei/v1/player?prettyPrint=false").openConnection();
        con.setRequestMethod("POST");
        con.setDoOutput(true);
        con.setConnectTimeout(15000);
        con.setReadTimeout(20000);
        con.setRequestProperty("Content-Type", "application/json");
        con.setRequestProperty("User-Agent", c.ua);
        con.setRequestProperty("X-YouTube-Client-Name", c.id);
        con.setRequestProperty("X-YouTube-Client-Version", c.version);
        con.setRequestProperty("Origin", "https://www.youtube.com");
        if (visitorData != null && !visitorData.isEmpty()) con.setRequestProperty("X-Goog-Visitor-Id", visitorData);
        try (OutputStream os = con.getOutputStream()) {
            os.write(body.toString().getBytes("UTF-8"));
        }
        int code = con.getResponseCode();
        if (code != 200) throw new Exception("YouTube antwortet mit HTTP " + code);
        InputStream in = con.getInputStream();
        if ("gzip".equalsIgnoreCase(con.getContentEncoding())) in = new GZIPInputStream(in);
        JSONObject json = new JSONObject(readAll(in));

        JSONObject status = json.optJSONObject("playabilityStatus");
        if (status != null && !"OK".equals(status.optString("status"))) {
            throw new Exception(status.optString("reason", "Video nicht verfügbar"));
        }

        Result r = new Result();
        JSONObject details = json.optJSONObject("videoDetails");
        if (details != null) r.title = details.optString("title", r.title);

        JSONObject sd = json.optJSONObject("streamingData");
        if (sd == null) throw new Exception("Keine Stream-Daten");

        // Bestes M4A-Audio (AAC) – zum Zusammenfügen mit H.264-Video und als Audio-Download
        JSONObject bestAudio = null;
        JSONArray adaptive = sd.optJSONArray("adaptiveFormats");
        if (adaptive != null) {
            for (int i = 0; i < adaptive.length(); i++) {
                JSONObject f = adaptive.getJSONObject(i);
                if (!f.has("url")) continue;
                if (f.optString("mimeType").startsWith("audio/mp4")
                        && (bestAudio == null || f.optLong("bitrate") > bestAudio.optLong("bitrate"))) {
                    bestAudio = f;
                }
            }
        }

        // Video mit Ton in einer Datei (meist 360p)
        JSONArray muxed = sd.optJSONArray("formats");
        if (muxed != null) {
            for (int i = 0; i < muxed.length(); i++) {
                JSONObject f = muxed.getJSONObject(i);
                if (!f.has("url")) continue;
                Option o = new Option();
                o.videoUrl = f.getString("url");
                o.videoSize = f.optLong("contentLength", 0);
                o.userAgent = c.ua;
                o.label = "Video " + f.optString("qualityLabel", "") + " (MP4, schnell)" + size(o.videoSize);
                r.options.add(o);
            }
        }

        // Höhere Auflösungen: H.264-Video + AAC-Audio, werden nach dem Download zusammengefügt
        if (adaptive != null && bestAudio != null) {
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < adaptive.length(); i++) {
                JSONObject f = adaptive.getJSONObject(i);
                if (!f.has("url")) continue;
                String mime = f.optString("mimeType");
                if (!mime.startsWith("video/mp4") || !mime.contains("avc1")) continue;
                String q = f.optString("qualityLabel", f.optInt("height") + "p");
                if (f.optInt("height") < 480 || !seen.add(q)) continue;
                Option o = new Option();
                o.videoUrl = f.getString("url");
                o.videoSize = f.optLong("contentLength", 0);
                o.audioUrl = bestAudio.getString("url");
                o.audioSize = bestAudio.optLong("contentLength", 0);
                o.userAgent = c.ua;
                o.label = "Video " + q + " (MP4)" + size(o.videoSize + o.audioSize);
                r.options.add(o);
            }
            Option a = new Option();
            a.audioUrl = bestAudio.getString("url");
            a.audioSize = bestAudio.optLong("contentLength", 0);
            a.audioOnly = true;
            a.userAgent = c.ua;
            a.label = "Nur Audio (M4A, " + (bestAudio.optLong("bitrate") / 1000) + " kbit/s)" + size(a.audioSize);
            r.options.add(a);
        }
        return r;
    }

    private static String size(long bytes) {
        if (bytes <= 0) return "";
        return String.format(java.util.Locale.GERMANY, " – %.1f MB", bytes / 1048576.0);
    }

    static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        return out.toString("UTF-8");
    }
}
