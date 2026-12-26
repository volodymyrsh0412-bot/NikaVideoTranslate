package ua.nika.vidtrans;

import android.content.Context;

import org.schabi.newpipe.extractor.MediaFormat;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.AudioTrackType;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.VideoStream;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** YouTube та інші сайти через NewPipeExtractor. Вибір потоків — як у Ніці Плейстрім 52. */
final class Yt {
    private static boolean inited = false;

    private Yt() { }

    static synchronized void init(Context c) {
        try {
            Class.forName("org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper")
                    .getMethod("setConsentAccepted", boolean.class).invoke(null, true);
        } catch (Throwable ignored) { }
        if (inited) return;
        NewPipe.init(NpDownloader.get(), new Localization("uk", "UA"), new ContentCountry("UA"));
        inited = true;
        Journal.add(c, "NewPipeExtractor " + BuildConfig.NPE_VERSION + " готовий");
    }

    static boolean isYoutube(String url) {
        return url != null && (url.contains("youtube.com") || url.contains("youtu.be"));
    }

    private static final Pattern URL = Pattern.compile("https?://\\S+");

    /** Посилання з тексту (YouTube і Плейстрім діляться текстом із назвою і посиланням). */
    static String urlIn(String text) {
        if (text == null) return "";
        Matcher m = URL.matcher(text);
        return m.find() ? m.group().replaceAll("[)\\]}>,.]+$", "") : "";
    }

    static StreamInfo stream(String url) throws Exception {
        return StreamInfo.getInfo(isYoutube(url) ? ServiceList.YouTube : NewPipe.getServiceByUrl(url), url);
    }

    static int height(VideoStream v) {
        int h = v.getHeight();
        if (h > 0) return h;
        try {
            return Integer.parseInt(v.getResolution().replaceAll("p.*", "").replaceAll("[^0-9]", ""));
        } catch (Exception e) {
            return 0;
        }
    }

    private static boolean dubbed(AudioStream a) {
        try {
            return a.getAudioTrackType() != null && a.getAudioTrackType() != AudioTrackType.ORIGINAL;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Звукова доріжка ролика (оригінал або дубляж якоюсь мовою). */
    static final class Track {
        String id = "";
        String lang = "";       // код мови: en, uk…
        String name = "";
        boolean original = true;

        String label() {
            String n = lang.isEmpty() ? (name.isEmpty() ? "без назви" : name) : Langs.name(lang);
            return n + (original ? " (оригінал)" : " (дубляж)");
        }
    }

    private static String trackId(AudioStream a) {
        try {
            String id = a.getAudioTrackId();
            return id == null ? "" : id;
        } catch (Throwable t) {
            return "";
        }
    }

    /** Усі звукові доріжки ролика (по одній на мову). */
    static List<Track> tracks(StreamInfo s) {
        List<Track> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (AudioStream a : s.getAudioStreams()) {
            String id = trackId(a);
            if (!seen.add(id)) continue;
            Track t = new Track();
            t.id = id;
            try {
                java.util.Locale l = a.getAudioLocale();
                if (l != null) t.lang = l.getLanguage();
            } catch (Throwable ignored) { }
            try {
                String n = a.getAudioTrackName();
                if (n != null) t.name = n;
            } catch (Throwable ignored) { }
            t.original = !dubbed(a);
            out.add(t);
        }
        return out;
    }

    /** Мова оригінальної доріжки, якщо YouTube її вказав; інакше "". */
    static String originalLang(StreamInfo s) {
        for (Track t : tracks(s)) if (t.original && !t.lang.isEmpty()) return t.lang;
        return "";
    }

    /** Звук: вибрана доріжка (trackId) або оригінал (не дубляж), близько 128 кбіт/с. */
    static AudioStream audio(StreamInfo s, String wantTrack) {
        List<AudioStream> list = new ArrayList<>();
        if (wantTrack != null && !wantTrack.isEmpty()) {
            for (AudioStream a : s.getAudioStreams()) if (wantTrack.equals(trackId(a))) list.add(a);
        }
        if (list.isEmpty()) for (AudioStream a : s.getAudioStreams()) if (!dubbed(a)) list.add(a);
        if (list.isEmpty()) list.addAll(s.getAudioStreams());
        AudioStream best = null;
        for (AudioStream a : list) {
            if (best == null || Math.abs(a.getAverageBitrate() - 128) < Math.abs(best.getAverageBitrate() - 128)) best = a;
        }
        return best;
    }

    /** Відео без звуку не вище maxH (якщо таких немає — найменше). */
    static VideoStream videoOnly(StreamInfo s, int maxH) {
        VideoStream best = null, lowest = null;
        for (VideoStream v : s.getVideoOnlyStreams()) {
            int h = height(v);
            if (lowest == null || h < height(lowest)) lowest = v;
            if (h <= maxH && (best == null || h > height(best)
                    || (h == height(best) && v.getFormat() == MediaFormat.MPEG_4 && best.getFormat() != MediaFormat.MPEG_4))) {
                best = v;
            }
        }
        return best != null ? best : lowest;
    }

    /** Відео разом зі звуком (звичайно 360p). */
    static VideoStream muxed(StreamInfo s, int maxH) {
        VideoStream best = null;
        for (VideoStream v : s.getVideoStreams()) {
            if (v.getFormat() != MediaFormat.MPEG_4) continue;
            if (best == null || (height(v) <= maxH && height(v) > height(best))) best = v;
        }
        if (best == null && !s.getVideoStreams().isEmpty()) best = s.getVideoStreams().get(0);
        return best;
    }

    /** YouTube показує це відео лише після входу в акаунт. */
    static boolean needLogin(Throwable e) {
        String n = e.getClass().getSimpleName();
        return n.contains("AgeRestricted") || n.contains("SignInConfirmNotBot");
    }

    /** Коротке пояснення помилки людською мовою. */
    static String why(Throwable e) {
        String n = e.getClass().getSimpleName();
        String m = String.valueOf(e.getMessage());
        if (n.contains("AgeRestricted")) return "Ролик для дорослих, без входу його не відкрити.";
        if (n.contains("Private")) return "Ролик приватний.";
        if (n.contains("GeographicRestriction")) return "Ролик недоступний у вашій країні.";
        if (n.contains("Paid") || n.contains("YoutubeMusicPremium")) return "Ролик платний.";
        if (n.contains("SignInConfirmNotBot") || n.contains("ReCaptcha")) return "YouTube тимчасово обмежив доступ. Спробуйте пізніше.";
        if (n.contains("ContentNotAvailable")) return "Ролик недоступний.";
        if (e instanceof java.io.IOException) return "Немає зв'язку з інтернетом або сайт не відповідає.";
        return "Помилка: " + n + (m.equals("null") ? "" : " " + m);
    }
}
