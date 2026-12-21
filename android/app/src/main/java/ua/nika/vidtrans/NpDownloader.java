package ua.nika.vidtrans;

import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/** Ніка Плейстрім: мережа для NewPipeExtractor (звичайний HttpURLConnection, без зайвих бібліотек). */
final class NpDownloader extends Downloader {
    static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0";
    /** Як у NewPipe: без цього YouTube інколи показує «обмежений режим». */
    private static final String YT_COOKIE = "PREF=f2=8000000";

    private static NpDownloader instance;

    static synchronized NpDownloader get() {
        if (instance == null) instance = new NpDownloader();
        return instance;
    }

    private NpDownloader() { }

    @Override
    public Response execute(final Request request) throws IOException, ReCaptchaException {
        String url = request.url();
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            try {
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(20000);
                c.setReadTimeout(30000);
                c.setRequestMethod(request.httpMethod());
                c.setRequestProperty("User-Agent", USER_AGENT);
                c.setRequestProperty("Accept-Encoding", "gzip");
                if (url.contains("youtube.com")) c.setRequestProperty("Cookie", YT_COOKIE);
                Map<String, List<String>> headers = request.headers();
                if (headers != null) {
                    for (Map.Entry<String, List<String>> h : headers.entrySet()) {
                        if (h.getKey() == null || h.getValue() == null) continue;
                        boolean first = true;
                        for (String v : h.getValue()) {
                            if (first) c.setRequestProperty(h.getKey(), v);
                            else c.addRequestProperty(h.getKey(), v);
                            first = false;
                        }
                    }
                }
                byte[] data = request.dataToSend();
                if (data != null) {
                    c.setDoOutput(true);
                    c.setFixedLengthStreamingMode(data.length);
                    try (OutputStream o = c.getOutputStream()) {
                        o.write(data);
                    }
                }
                int code = c.getResponseCode();
                if (code == 429) throw new ReCaptchaException("reCaptcha Challenge requested", url);
                if (code >= 300 && code < 400 && c.getHeaderField("Location") != null && hop < 5) {
                    url = new URL(new URL(url), c.getHeaderField("Location")).toString();
                    continue;
                }
                InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
                String body = "";
                if (in != null) {
                    if ("gzip".equalsIgnoreCase(c.getContentEncoding())) in = new GZIPInputStream(in);
                    try (InputStream s = in) {
                        body = read(s);
                    }
                }
                Map<String, List<String>> resp = new HashMap<>();
                for (Map.Entry<String, List<String>> e : c.getHeaderFields().entrySet()) {
                    if (e.getKey() != null) resp.put(e.getKey(), e.getValue());
                }
                return new Response(code, c.getResponseMessage(), resp, body, url);
            } finally {
                c.disconnect();
            }
        }
        throw new IOException("too many redirects: " + request.url());
    }

    static String read(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int r;
        while ((r = in.read(buf)) > 0) b.write(buf, 0, r);
        return new String(b.toByteArray(), StandardCharsets.UTF_8);
    }

    /** Простий GET для RSS підписок. */
    static String getText(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(20000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", USER_AGENT);
            int code = c.getResponseCode();
            if (code < 200 || code > 299) throw new IOException("HTTP " + code + " " + url);
            try (InputStream in = c.getInputStream()) {
                return read(in);
            }
        } finally {
            c.disconnect();
        }
    }
}
