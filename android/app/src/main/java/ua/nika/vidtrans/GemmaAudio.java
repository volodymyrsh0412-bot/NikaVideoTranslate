package ua.nika.vidtrans;

import java.io.File;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

/**
 * Gemma 4 (E2B, E4B) на телефоні слухає уривок звуку (WAV, моно 16 кГц) і повертає текст: переклад або дослівний
 * запис. Бібліотека LiteRT-LM викликається через reflection, тож код не залежить від її версії; якщо бібліотека
 * не вміє звук, помилка це прямо каже. Модель вантажиться в пам'ять один раз і звільняється після простою.
 */
public final class GemmaAudio {
    public interface Log {
        void add(String line);
    }

    private static final String PKG = "com.google.ai.edge.litertlm.";
    private static final long IDLE_MS = 3 * 60 * 1000L;

    private static Object engine;
    private static String enginePath;
    private static long lastUse;
    private static Thread idleWatch;

    private GemmaAudio() { }

    /** Чи є в бібліотеці все потрібне для звуку. */
    public static boolean libraryReady() {
        try {
            Class.forName(PKG + "Engine");
            Class.forName(PKG + "Content$AudioBytes");
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Знайти файл моделі (.litertlm) у теках; найбільший, з «gemma» у назві — першим. */
    public static File findModel(List<File> dirs) {
        List<File> found = new ArrayList<>();
        for (File d : dirs) scan(d, 0, found);
        File best = null;
        for (File f : found) {
            boolean g = f.getName().toLowerCase().contains("gemma");
            boolean bg = best != null && best.getName().toLowerCase().contains("gemma");
            if (best == null || (g && !bg) || (g == bg && f.length() > best.length())) best = f;
        }
        return best;
    }

    private static void scan(File d, int depth, List<File> out) {
        if (d == null || depth > 5) return;
        File[] list = d.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f.isDirectory()) scan(f, depth + 1, out);
            else if (f.getName().endsWith(".litertlm") && f.length() > 100_000_000L) out.add(f);
        }
    }

    /** Текст відповіді моделі на звук + завдання. Викликати не з головного потоку. */
    public static synchronized String run(String modelPath, String cacheDir, byte[] wav, String prompt, Log log) throws Exception {
        if (!libraryReady()) throw new IllegalStateException("бібліотека моделі не вміє звук (потрібна новіша LiteRT-LM)");
        if (engine != null && !modelPath.equals(enginePath)) release();
        if (engine == null) {
            long t0 = System.currentTimeMillis();
            engine = load(modelPath, cacheDir);
            enginePath = modelPath;
            if (log != null) log.add("Gemma зі звуком завантажено в пам'ять за " + (System.currentTimeMillis() - t0) + " мс: " + new File(modelPath).getName());
            watchIdle();
        }
        lastUse = System.currentTimeMillis();
        Object conv = call0(engine, "createConversation");
        try {
            Class<?> content = Class.forName(PKG + "Content");
            Object audio = Class.forName(PKG + "Content$AudioBytes").getConstructor(byte[].class).newInstance((Object) wav);
            Object text = Class.forName(PKG + "Content$Text").getConstructor(String.class).newInstance(prompt);
            Object arr = Array.newInstance(content, 2);
            Array.set(arr, 0, audio);
            Array.set(arr, 1, text);
            Object contents = contentsOf(arr);
            Method send = null;
            for (Method m : conv.getClass().getMethods()) {
                if (m.getName().equals("sendMessage") && m.getParameterCount() == 1 && m.getParameterTypes()[0].isInstance(contents)) {
                    send = m;
                    break;
                }
            }
            if (send == null) throw new IllegalStateException("sendMessage(Contents) не знайдено");
            Object answer = send.invoke(conv, contents);
            lastUse = System.currentTimeMillis();
            return textOf(answer).trim();
        } finally {
            try {
                conv.getClass().getMethod("close").invoke(conv);
            } catch (Throwable ignored) { }
        }
    }

    public static synchronized void release() {
        if (engine != null) {
            try {
                engine.getClass().getMethod("close").invoke(engine);
            } catch (Throwable ignored) { }
            engine = null;
            enginePath = null;
        }
    }

    private static void watchIdle() {
        if (idleWatch != null && idleWatch.isAlive()) return;
        idleWatch = new Thread(() -> {
            while (true) {
                try {
                    Thread.sleep(30000);
                } catch (InterruptedException e) {
                    return;
                }
                synchronized (GemmaAudio.class) {
                    if (engine == null) return;
                    if (System.currentTimeMillis() - lastUse > IDLE_MS) {
                        release();
                        return;
                    }
                }
            }
        }, "gemma-audio-idle");
        idleWatch.setDaemon(true);
        idleWatch.start();
    }

    // ---------------- LiteRT-LM через reflection ----------------

    private static Object load(String path, String cacheDir) throws Exception {
        Object cpu = backendCpu();
        Class<?> cfgCls = Class.forName(PKG + "EngineConfig");
        Object cfg = config(cfgCls, path, cacheDir, cpu);
        Object eng = Class.forName(PKG + "Engine").getConstructor(cfgCls).newInstance(cfg);
        eng.getClass().getMethod("initialize").invoke(eng);
        return eng;
    }

    private static Object backendCpu() throws Exception {
        Class<?> c = Class.forName(PKG + "Backend$CPU");
        try {
            return c.getField("INSTANCE").get(null);           // старі версії: object CPU
        } catch (Exception ignored) { }
        try {
            return c.getConstructor().newInstance();
        } catch (NoSuchMethodException ignored) { }
        for (Constructor<?> k : c.getDeclaredConstructors()) {   // CPU(numOfThreads = …) зі значеннями за замовчуванням
            Class<?>[] p = k.getParameterTypes();
            if (p.length >= 2 && p[p.length - 1].getName().equals("kotlin.jvm.internal.DefaultConstructorMarker")) {
                Object[] a = new Object[p.length];
                int mask = 0;
                for (int i = 0; i < p.length - 2; i++) {
                    a[i] = zero(p[i]);
                    mask |= 1 << i;
                }
                a[p.length - 2] = mask;
                k.setAccessible(true);
                return k.newInstance(a);
            }
        }
        throw new IllegalStateException("Backend.CPU не створено");
    }

    /**
     * EngineConfig(modelPath, backend, visionBackend, audioBackend, maxNumTokens, cacheDir): перший рядок — шлях,
     * перший Backend — основний, третій (або останній) Backend — для звуку, другий рядок — тека кешу.
     */
    private static Object config(Class<?> cls, String path, String cacheDir, Object cpu) throws Exception {
        for (Constructor<?> k : cls.getDeclaredConstructors()) {
            Class<?>[] p = k.getParameterTypes();
            if (p.length < 3 || !p[p.length - 1].getName().equals("kotlin.jvm.internal.DefaultConstructorMarker")) continue;
            int n = p.length - 2;
            List<Integer> backends = new ArrayList<>();
            List<Integer> strings = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                if (p[i].isInstance(cpu)) backends.add(i);
                else if (p[i] == String.class) strings.add(i);
            }
            if (backends.size() < 2 || strings.isEmpty()) continue;   // без окремого Backend для звуку — стара версія
            Object[] a = new Object[p.length];
            int mask = 0;
            int main = backends.get(0);
            int audio = backends.size() >= 3 ? backends.get(2) : backends.get(backends.size() - 1);
            for (int i = 0; i < n; i++) {
                if (i == strings.get(0)) a[i] = path;
                else if (i == main || i == audio) a[i] = cpu;
                else if (strings.size() > 1 && i == strings.get(1) && cacheDir != null) a[i] = cacheDir;
                else {
                    a[i] = zero(p[i]);
                    mask |= 1 << i;
                }
            }
            a[p.length - 2] = mask;
            k.setAccessible(true);
            return k.newInstance(a);
        }
        throw new IllegalStateException("бібліотека моделі не вміє звук: немає audioBackend в EngineConfig");
    }

    private static Object contentsOf(Object contentArray) throws Exception {
        Class<?> cls = Class.forName(PKG + "Contents");
        for (Method m : cls.getMethods()) {
            if (m.getName().equals("of") && m.getParameterCount() == 1 && m.getParameterTypes()[0].isArray()
                    && Modifier.isStatic(m.getModifiers())) {
                return m.invoke(null, contentArray);
            }
        }
        Object comp = cls.getField("Companion").get(null);
        for (Method m : comp.getClass().getMethods()) {
            if (m.getName().equals("of") && m.getParameterCount() == 1 && m.getParameterTypes()[0].isArray()) {
                return m.invoke(comp, contentArray);
            }
        }
        for (Method m : comp.getClass().getMethods()) {
            if (m.getName().equals("of") && m.getParameterCount() == 1 && List.class.isAssignableFrom(m.getParameterTypes()[0])) {
                List<Object> l = new ArrayList<>();
                for (int i = 0; i < Array.getLength(contentArray); i++) l.add(Array.get(contentArray, i));
                return m.invoke(comp, l);
            }
        }
        throw new IllegalStateException("Contents.of не знайдено");
    }

    /** Текст відповіді: частини Content.Text, а якщо не вийшло — toString(). */
    private static String textOf(Object msg) {
        if (msg == null) return "";
        try {
            Object list = null;
            try {
                list = msg.getClass().getMethod("getContents").invoke(msg);
            } catch (NoSuchMethodException ignored) { }
            if (list != null) {
                try {
                    Object inner = list.getClass().getMethod("getContents").invoke(list);
                    if (inner instanceof List) list = inner;
                } catch (NoSuchMethodException ignored) { }
            }
            if (list instanceof List) {
                StringBuilder b = new StringBuilder();
                for (Object c : (List<?>) list) {
                    try {
                        Object t = c.getClass().getMethod("getText").invoke(c);
                        if (t != null) b.append(t);
                    } catch (NoSuchMethodException ignored) { }
                }
                if (b.length() > 0) return b.toString();
            }
        } catch (Throwable ignored) { }
        return String.valueOf(msg);
    }

    private static Object call0(Object target, String name) throws Exception {
        try {
            return target.getClass().getMethod(name).invoke(target);
        } catch (NoSuchMethodException e) {
            for (Method m : target.getClass().getMethods()) {
                if (m.getName().equals(name + "$default") && Modifier.isStatic(m.getModifiers())) {
                    Class<?>[] p = m.getParameterTypes();
                    Object[] args = new Object[p.length];
                    args[0] = target;
                    int mask = 0;
                    for (int i = 1; i < p.length - 2; i++) {
                        args[i] = zero(p[i]);
                        mask |= 1 << (i - 1);
                    }
                    args[p.length - 2] = mask;
                    args[p.length - 1] = null;
                    return m.invoke(null, args);
                }
            }
            for (Method m : target.getClass().getMethods()) {
                if (m.getName().equals(name) && m.getParameterCount() == 1) return m.invoke(target, (Object) null);
            }
            throw e;
        }
    }

    private static Object zero(Class<?> t) {
        if (t == boolean.class) return false;
        if (t == int.class) return 0;
        if (t == long.class) return 0L;
        if (t == float.class) return 0f;
        if (t == double.class) return 0d;
        if (t == short.class) return (short) 0;
        if (t == byte.class) return (byte) 0;
        if (t == char.class) return (char) 0;
        return null;
    }

    /** Завдання для моделі. translate=false — дослівно мовою оригіналу. */
    public static String prompt(boolean translate, String targetEnglish, String before) {
        String ctx = before == null || before.isEmpty() ? "" : " The previous phrase was: \"" + before + "\" (do not repeat it).";
        if (translate) {
            return "Translate the speech in this audio clip into " + targetEnglish + "." + ctx
                    + " Answer only with the translation, in one line, without quotes or comments."
                    + " If there is no speech (music, silence, noise), answer with nothing.";
        }
        return "Transcribe the speech in this audio clip word for word in its original language." + ctx
                + " Answer only with the text, in one line, without quotes or comments."
                + " If there is no speech (music, silence, noise), answer with nothing.";
    }
}
