package ua.nika.vidtrans;

import androidx.media3.common.C;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.audio.BaseAudioProcessor;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Збірка 4: притишує в звуку відео саме голос, а музику й фон лишає.
 * Голос — це смуга приблизно 250–3500 Гц у «центрі» стерео (однаковий у лівому і правому каналі). Чотири фільтри
 * притишують цю смугу до gain (0..1), бас, високі й широке стерео майже не змінюються. gain = 1 — звук без змін.
 * Повного відокремлення голосу від музики це не дає, але голос стає значно тихішим.
 */
final class VoiceDuck extends BaseAudioProcessor {
    private static final double[] BANDS = {300, 600, 1200, 2400};   // смуги голосу (перевірено тестом: бас і верх лишаються)
    private static final double Q = 1.6, K = 0.8;

    private volatile float target = 1f;
    private float gain = 1f, applied = -1f;
    private int channels = 0;
    private int rate = 44100;
    private final Peak[] eq = {new Peak(), new Peak(), new Peak(), new Peak()};

    /** 0..1: скільки лишити від голосу. 1 — не притишувати. */
    void setGain(float g) {
        target = Math.max(0f, Math.min(1f, g));
    }

    @Override
    protected AudioFormat onConfigure(AudioFormat in) throws UnhandledAudioFormatException {
        if (in.encoding != C.ENCODING_PCM_16BIT || in.channelCount < 1 || in.channelCount > 8) return AudioFormat.NOT_SET;
        channels = in.channelCount;
        rate = in.sampleRate;
        applied = -1f;
        return in;
    }

    private void apply(float g) {
        double db = K * Math.max(-30, 20 * Math.log10(Math.max(g, 0.03)));
        for (int i = 0; i < eq.length; i++) eq[i].set(rate, BANDS[i], Q, db);
        applied = g;
    }

    private float run(float x) {
        for (Peak p : eq) x = p.run(x);
        return x;
    }

    @Override
    public void queueInput(ByteBuffer input) {
        int bytes = input.remaining();
        if (bytes == 0) return;
        ByteBuffer out = replaceOutputBuffer(bytes);
        ByteBuffer in = input.order(ByteOrder.LITTLE_ENDIAN);
        out.order(ByteOrder.LITTLE_ENDIAN);
        int ch = channels;
        int block = Math.max(1, rate / 100);                 // гучність міняється плавно, кроками по 10 мс
        int n = 0;
        while (in.remaining() >= ch * 2) {
            if (n++ % block == 0) {
                float t = target;
                if (gain < t) gain = Math.min(t, gain + 0.04f);
                else if (gain > t) gain = Math.max(t, gain - 0.04f);
                if (Math.abs(gain - applied) > 0.005f) apply(gain);
            }
            boolean off = gain >= 0.999f;
            if (ch == 1) {
                float m = in.getShort();
                out.putShort(off ? (short) m : clip(run(m)));
            } else {
                float l = in.getShort(), r = in.getShort();
                if (off) {
                    out.putShort((short) l);
                    out.putShort((short) r);
                } else {
                    float mid = (l + r) * 0.5f, side = (l - r) * 0.5f;
                    float mid2 = run(mid);
                    out.putShort(clip(mid2 + side));
                    out.putShort(clip(mid2 - side));
                }
                for (int k = 2; k < ch; k++) out.putShort(in.getShort());   // інші канали (5.1) — без змін
            }
        }
        input.position(input.limit());
        out.flip();
    }

    @Override
    protected void onFlush() {
        for (Peak p : eq) p.reset();
    }

    private static short clip(float v) {
        return (short) Math.max(-32768, Math.min(32767, Math.round(v)));
    }

    /** Дзвоноподібний фільтр (RBJ peaking EQ): глушить смугу на db децибел. */
    static final class Peak {
        private float b0, b1, b2, a1, a2, z1, z2;

        void set(int fs, double f, double q, double db) {
            double A = Math.pow(10, db / 40), w = 2 * Math.PI * f / fs, al = Math.sin(w) / (2 * q), cs = Math.cos(w);
            double a0 = 1 + al / A;
            b0 = (float) ((1 + al * A) / a0);
            b1 = (float) (-2 * cs / a0);
            b2 = (float) ((1 - al * A) / a0);
            a1 = (float) (-2 * cs / a0);
            a2 = (float) ((1 - al / A) / a0);
        }

        void reset() {
            z1 = 0;
            z2 = 0;
        }

        float run(float x) {
            float y = b0 * x + z1;
            z1 = b1 * x - a1 * y + z2;
            z2 = b2 * x - a2 * y;
            return y;
        }
    }
}
