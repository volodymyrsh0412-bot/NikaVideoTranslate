package ua.nika.vidtrans;

import android.content.Context;

import androidx.media3.common.C;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.DefaultAudioSink;
import androidx.media3.exoplayer.audio.TeeAudioProcessor;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Звук відео прямо з програвача (без дозволу «запис екрана»): копія кожного шматка звуку йде в Segmenter.
 * Гучність програвача (притишення) на копію не впливає — розпізнавання чує оригінал повністю.
 */
final class Tap implements TeeAudioProcessor.AudioBufferSink {
    private final Context app;
    final Segmenter seg;
    /** Збірка 4: притишення тільки голосу (після копії для розпізнавання — розпізнавач чує оригінал). */
    final VoiceDuck voice = new VoiceDuck();
    private short[] tmp = new short[8192];
    private boolean warned = false;

    Tap(Context c, Segmenter seg) {
        this.app = c.getApplicationContext();
        this.seg = seg;
    }

    /** Фабрика програвача, де звук проходить через цей Tap. */
    DefaultRenderersFactory renderers(Context c) {
        final Tap self = this;
        return new DefaultRenderersFactory(c) {
            @Override
            protected AudioSink buildAudioSink(Context context, boolean enableFloatOutput, boolean enableAudioTrackPlaybackParams) {
                return new DefaultAudioSink.Builder(context)
                        .setEnableFloatOutput(enableFloatOutput)
                        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                        .setAudioProcessors(new AudioProcessor[]{new TeeAudioProcessor(self), voice})
                        .build();
            }
        };
    }

    private int encoding = C.ENCODING_PCM_16BIT;

    @Override
    public void flush(int sampleRateHz, int channelCount, int enc) {
        encoding = enc;
        seg.format(sampleRateHz, channelCount);
        Journal.add(app, "звук відео: " + sampleRateHz + " Гц, каналів " + channelCount + ", кодування " + enc);
    }

    @Override
    public void handleBuffer(ByteBuffer buffer) {
        ByteBuffer b = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        int n;
        if (encoding == C.ENCODING_PCM_16BIT) {
            n = b.remaining() / 2;
            if (tmp.length < n) tmp = new short[n];
            b.asShortBuffer().get(tmp, 0, n);
        } else if (encoding == C.ENCODING_PCM_FLOAT) {
            n = b.remaining() / 4;
            if (tmp.length < n) tmp = new short[n];
            for (int i = 0; i < n; i++) {
                float f = b.getFloat();
                tmp[i] = (short) Math.max(-32768, Math.min(32767, Math.round(f * 32767f)));
            }
        } else {
            if (!warned) {
                warned = true;
                Journal.add(app, "звук відео: кодування " + encoding + " не підтримане, переклад не почує звуку");
            }
            return;
        }
        seg.feed(tmp, n);
    }
}
