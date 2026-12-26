package ua.nika.vidtrans;

import android.content.Context;
import android.net.Uri;

import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.dash.DashMediaSource;
import androidx.media3.exoplayer.dash.DefaultDashChunkSource;
import androidx.media3.exoplayer.dash.manifest.DashManifest;
import androidx.media3.exoplayer.dash.manifest.DashManifestParser;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.MergingMediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;

import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubeOtfDashManifestCreator;
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubeProgressiveDashManifestCreator;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.DeliveryMethod;
import org.schabi.newpipe.extractor.stream.Stream;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamType;
import org.schabi.newpipe.extractor.stream.VideoStream;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

/** Джерело для програвача — так само, як у Ніці Плейстрім (DASH-маніфест для окремих потоків, мережа через YtDataSource). */
final class Media {
    private Media() { }

    static String lastChoice = "";

    private static YtDataSource.Factory dash() {
        return new YtDataSource.Factory().setRangeParameterEnabled(true).setRnParameterEnabled(true);
    }

    private static YtDataSource.Factory progressive() {
        return new YtDataSource.Factory().setRangeParameterEnabled(false).setRnParameterEnabled(true);
    }

    private static YtDataSource.Factory hls() {
        return new YtDataSource.Factory().setRangeParameterEnabled(false).setRnParameterEnabled(false);
    }

    private static MediaItem.Builder item(String id, String title) {
        return new MediaItem.Builder().setMediaId(id)
                .setMediaMetadata(new MediaMetadata.Builder().setTitle(title).setDisplayTitle(title).build());
    }

    /** Файл на телефоні. */
    static MediaSource local(Context c, Uri uri, String title) {
        lastChoice = "файл на телефоні";
        return new ProgressiveMediaSource.Factory(new DefaultDataSource.Factory(c))
                .createMediaSource(item(uri.toString(), title).setUri(uri).build());
    }

    static MediaSource build(StreamInfo s) throws Exception {
        return build(s, "");
    }

    /** track — id звукової доріжки (дубляж) або "" для оригіналу. */
    static MediaSource build(StreamInfo s, String track) throws Exception {
        String title = s.getName();
        StreamType type = s.getStreamType();
        if ((type == StreamType.LIVE_STREAM || type == StreamType.AUDIO_LIVE_STREAM) && Yt.isYoutube(s.getUrl())) {
            String h = s.getHlsUrl();
            if (h == null || h.isEmpty()) throw new IllegalStateException("Пряма трансляція без адреси HLS");
            lastChoice = "пряма трансляція HLS";
            return new HlsMediaSource.Factory(hls()).createMediaSource(item(s.getUrl(), title).setUri(Uri.parse(h)).build());
        }
        AudioStream a = Yt.audio(s, track);
        VideoStream v = Yt.videoOnly(s, 480);
        if (v != null && a != null) {
            lastChoice = "відео " + Yt.height(v) + "p " + v.getFormat() + ", звук " + a.getAverageBitrate() + " кбіт/с"
                    + (track == null || track.isEmpty() ? "" : ", доріжка " + track);
            return new MergingMediaSource(true, source(s, v, title), source(s, a, title));
        }
        VideoStream m = Yt.muxed(s, 480);
        if (m != null) {
            lastChoice = "відео зі звуком " + Yt.height(m) + "p";
            return source(s, m, title);
        }
        if (a != null) {
            lastChoice = "лише звук";
            return source(s, a, title);
        }
        throw new IllegalStateException("Немає потоків для відтворення");
    }

    private static MediaSource source(StreamInfo s, Stream st, String title) throws Exception {
        String url = st.getContent();
        MediaItem it = item(s.getUrl(), title).setUri(Uri.parse(url)).setCustomCacheKey(url).build();
        if (!Yt.isYoutube(s.getUrl())) {
            DefaultHttpDataSource.Factory f = new DefaultHttpDataSource.Factory()
                    .setUserAgent(NpDownloader.USER_AGENT).setAllowCrossProtocolRedirects(true);
            switch (st.getDeliveryMethod()) {
                case HLS: return new HlsMediaSource.Factory(f).createMediaSource(it);
                case DASH: return new DashMediaSource.Factory(f).createMediaSource(it);
                default: return new ProgressiveMediaSource.Factory(f).createMediaSource(it);
            }
        }
        DeliveryMethod dm = st.getDeliveryMethod();
        boolean separate = st instanceof AudioStream || (st instanceof VideoStream && ((VideoStream) st).isVideoOnly());
        if (dm == DeliveryMethod.PROGRESSIVE_HTTP && separate && st.getItagItem() != null) {
            try {
                String mpd = YoutubeProgressiveDashManifestCreator.fromProgressiveStreamingUrl(url, st.getItagItem(), s.getDuration());
                return dashSource(mpd, st, it);
            } catch (Exception ignored) { }
        }
        if (dm == DeliveryMethod.DASH && st.getItagItem() != null) {
            String mpd = YoutubeOtfDashManifestCreator.fromOtfStreamingUrl(url, st.getItagItem(), s.getDuration());
            return dashSource(mpd, st, it);
        }
        if (dm == DeliveryMethod.HLS) return new HlsMediaSource.Factory(hls()).createMediaSource(it);
        return new ProgressiveMediaSource.Factory(progressive()).createMediaSource(it);
    }

    private static MediaSource dashSource(String mpd, Stream st, MediaItem it) throws Exception {
        String m = st.getManifestUrl();
        DashManifest manifest = new DashManifestParser().parse(Uri.parse(m == null ? "" : m),
                new ByteArrayInputStream(mpd.getBytes(StandardCharsets.UTF_8)));
        YtDataSource.Factory f = dash();
        return new DashMediaSource.Factory(new DefaultDashChunkSource.Factory(f), f).createMediaSource(manifest, it);
    }
}
