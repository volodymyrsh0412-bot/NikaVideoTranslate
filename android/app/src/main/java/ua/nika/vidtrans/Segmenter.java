package ua.nika.vidtrans;

/**
 * Ріже звук відео на уривки-фрази для розпізнавання. Звук приходить будь-якої частоти і кількості каналів
 * (16 біт), тут він стає моно 16 кГц. Уривок закінчується на паузі в мові (після мінімальної довжини) або
 * на найбільшій довжині. Уривки без мови (тиша) не віддаються. Без Android — перевіряється тестами.
 */
final class Segmenter {
    static final int RATE = 16000;
    private static final int FRAME = RATE / 50;            // 20 мс
    private static final int PREROLL = 10;                 // 200 мс перед початком мови

    interface Sink {
        void onSegment(short[] pcm16k, int speechFrames);
    }

    private final Sink sink;
    private volatile int maxMs = 6000;
    private volatile boolean on = false;

    // перетворення частоти
    private int inRate = 0, channels = 0;
    private double step = 1, phase = 0;
    private long acc = 0;
    private int accN = 0;

    // кадр 20 мс
    private final short[] frame = new short[FRAME];
    private int frameN = 0;

    // уривок
    private short[] seg = new short[RATE * 12];
    private int segN = 0;
    private boolean inSpeech = false;
    private int speechFrames = 0, quietFrames = 0;
    private final short[] pre = new short[FRAME * PREROLL];
    private int preN = 0;
    private double floor = 200;

    Segmenter(Sink sink) {
        this.sink = sink;
    }

    void setMaxMs(int ms) {
        maxMs = Math.max(2000, Math.min(10000, ms));
    }

    /** Увімкнути або вимкнути (вимкнено — звук не збирається). */
    synchronized void setOn(boolean v) {
        on = v;
        carry = null;
        resetSegment();
    }

    /** Новий формат звуку або перемотування: почати заново. */
    synchronized void format(int sampleRate, int ch) {
        carry = null;
        inRate = sampleRate;
        channels = Math.max(1, ch);
        step = sampleRate > 0 ? sampleRate / (double) RATE : 1;
        phase = 0;
        acc = 0;
        accN = 0;
        frameN = 0;
        resetSegment();
    }

    private void resetSegment() {
        segN = 0;
        inSpeech = false;
        speechFrames = 0;
        quietFrames = 0;
        preN = 0;
    }

    /** Звук 16 біт, кадри по channels відліків. */
    synchronized void feed(short[] interleaved, int count) {
        if (!on || inRate <= 0) return;
        int ch = channels;
        for (int i = 0; i + ch <= count; i += ch) {
            int sum = 0;
            for (int k = 0; k < ch; k++) sum += interleaved[i + k];
            acc += sum / ch;
            accN++;
            phase += 1;
            if (phase >= step) {
                short s = (short) (acc / accN);
                acc = 0;
                accN = 0;
                while (phase >= step) {      // при низькій частоті (8 кГц) один відлік іде двічі
                    phase -= step;
                    frame[frameN++] = s;
                    if (frameN == FRAME) {
                        onFrame();
                        frameN = 0;
                    }
                }
            }
        }
    }

    private void onFrame() {
        double e = 0;
        for (short s : frame) e += (double) s * s;
        double rms = Math.sqrt(e / FRAME);
        boolean speech = rms > Math.max(350, floor * 2.2);
        // Рівень фону: швидко вниз, повільно вгору.
        floor = rms < floor ? floor * 0.9 + rms * 0.1 : floor * 0.998 + rms * 0.002;
        // Не вище 1200: інакше під постійну музику мову перестане бути чути (краще зайвий уривок, ніж пропуск).
        if (floor > 1200) floor = 1200;

        if (!inSpeech) {
            // Зберігаємо 200 мс перед мовою, щоб не обрізати перший склад.
            if (preN == pre.length) {
                System.arraycopy(pre, FRAME, pre, 0, pre.length - FRAME);
                preN -= FRAME;
            }
            System.arraycopy(frame, 0, pre, preN, FRAME);
            preN += FRAME;
            if (!speech) quietTick();
            if (speech) {
                inSpeech = true;
                segN = 0;
                append(pre, preN);
                preN = 0;
                speechFrames = 1;
                quietFrames = 0;
            }
            return;
        }
        append(frame, FRAME);
        if (speech) {
            speechFrames++;
            quietFrames = 0;
        } else {
            quietFrames++;
        }
        int ms = segN * 1000 / RATE;
        boolean pauseEnd = quietFrames >= 30 && ms >= 1200;                      // пауза 600 мс
        boolean shortPause = quietFrames >= 13 && ms >= maxMs * 2 / 3;           // ближче до кінця досить 260 мс
        if (pauseEnd || shortPause || ms >= maxMs) emit();
    }

    private void append(short[] src, int n) {
        if (segN + n > seg.length) {
            short[] b = new short[Math.max(seg.length * 2, segN + n)];
            System.arraycopy(seg, 0, b, 0, segN);
            seg = b;
        }
        System.arraycopy(src, 0, seg, segN, n);
        segN += n;
    }

    // Збірка 4: короткий уривок (хвостик фрази) не йде окремо, а приклеюється до наступного,
    // інакше маленька модель повторює попередній переклад.
    private static final int MIN_MS = 2500;
    private short[] carry = null;
    private int carryQuiet = 0;

    private void emit() {
        int sf = speechFrames;
        // Хвіст тиші не потрібен (лишаємо 200 мс).
        int n = segN - Math.max(0, quietFrames - PREROLL) * FRAME;
        short[] out = new short[Math.max(0, n)];
        System.arraycopy(seg, 0, out, 0, out.length);
        resetSegment();
        if (sf < 12 || out.length == 0) return;              // менше 240 мс мови — шум
        if (carry != null) {
            short[] j = new short[carry.length + out.length];
            System.arraycopy(carry, 0, j, 0, carry.length);
            System.arraycopy(out, 0, j, carry.length, out.length);
            out = j;
            carry = null;
        }
        if (out.length * 1000L / RATE < MIN_MS) {
            carry = out;
            carryQuiet = 0;
            return;
        }
        sink.onSegment(out, sf);
    }

    /** Кадр тиші без мови: якщо хвостик чекає довше 1,5 с — віддати його самого. */
    private void quietTick() {
        if (carry == null) return;
        if (++carryQuiet >= 75) {
            short[] c = carry;
            carry = null;
            sink.onSegment(c, 0);
        }
    }

    /** Віддати те, що вже зібрано (пауза відео). */
    synchronized void flushNow() {
        if (inSpeech && segN > RATE / 2) emit();
        else resetSegment();
        if (carry != null) {
            short[] c = carry;
            carry = null;
            sink.onSegment(c, 0);
        }
    }

    /** WAV-файл (моно 16 кГц) для інтернет-розпізнавання. */
    static byte[] wav(short[] pcm) {
        int data = pcm.length * 2;
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(44 + data).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.put(new byte[]{'R', 'I', 'F', 'F'}).putInt(36 + data).put(new byte[]{'W', 'A', 'V', 'E'});
        b.put(new byte[]{'f', 'm', 't', ' '}).putInt(16).putShort((short) 1).putShort((short) 1)
                .putInt(RATE).putInt(RATE * 2).putShort((short) 2).putShort((short) 16);
        b.put(new byte[]{'d', 'a', 't', 'a'}).putInt(data);
        for (short s : pcm) b.putShort(s);
        return b.array();
    }

    static byte[] pcmBytes(short[] pcm) {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(pcm.length * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (short s : pcm) b.putShort(s);
        return b.array();
    }
}
