package de.tubeplus.app;

import android.net.Uri;
import android.webkit.WebResourceResponse;

import java.io.ByteArrayInputStream;

/** Netzwerk-Werbeblocker: blockiert bekannte Werbe- und Tracking-Anfragen (ähnlich Brave Shields). */
final class AdBlocker {

    private static final String[] BLOCKED_HOSTS = {
            "doubleclick.net",
            "googlesyndication.com",
            "googleadservices.com",
            "google-analytics.com",
            "googletagmanager.com",
            "googletagservices.com",
            "adservice.google.com",
            "imasdk.googleapis.com",
            "pagead2.googlesyndication.com",
            "ads.youtube.com",
            "adsense.google.com",
            "2mdn.net",
            "admob.com",
            "scorecardresearch.com",
    };

    private static final String[] BLOCKED_PATHS = {
            "/pagead/",
            "/api/stats/ads",
            "/api/stats/atr",
            "/ptracking",
            "/get_midroll_info",
            "/youtubei/v1/log_event",
            "/generate_204",
            "/csi_204",
            "/ad_data_204",
            "/pcs/activeview",
            "/ads/",
    };

    private AdBlocker() {}

    static boolean shouldBlock(Uri uri) {
        if (uri == null) return false;
        String host = uri.getHost();
        if (host == null) return false;
        host = host.toLowerCase();
        for (String h : BLOCKED_HOSTS) {
            if (host.equals(h) || host.endsWith("." + h)) return true;
        }
        if (host.endsWith("youtube.com") || host.endsWith("google.com")) {
            String path = uri.getPath();
            if (path != null) {
                for (String p : BLOCKED_PATHS) {
                    if (path.startsWith(p) || path.contains(p)) return true;
                }
            }
        }
        return false;
    }

    static WebResourceResponse emptyResponse() {
        return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
    }
}
