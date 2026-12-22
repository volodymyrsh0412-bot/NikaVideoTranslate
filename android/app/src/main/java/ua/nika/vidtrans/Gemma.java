package ua.nika.vidtrans;

import android.app.ActivityManager;
import android.app.DownloadManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;

import java.io.File;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Gemma на телефоні слухає уривок звуку і перекладає сказане.
 * 1) «Gemma в Ніці»: модель, уже завантажена в Ніці (Ніка 819+), — уривок іде Ніці, відповідь повертається.
 * 2) «Gemma в цій програмі»: своя копія моделі (для тих, у кого немає Ніки).
 */
final class Gemma {
    private Gemma() { }

    // ---------------- 1) Gemma в Ніці ----------------

    static final String NIKA = "ua.nika.app";
    private static final String AUDIO = "ua.nika.app.action.AUDIO_LOCAL";
    private static final String STATUS = "ua.nika.app.action.AUDIO_STATUS";
    static final String REPLY = "ua.nika.vidtrans.action.NIKA_REPLY";

    private static final Map<String, Object[]> answers = new ConcurrentHashMap<>();
    private static final Map<String, CountDownLatch> waits = new ConcurrentHashMap<>();
    private static int counter = 0;
    private static boolean warm = false;

    static boolean nikaInstalled(Context c) {
        return Live.installed(c, NIKA);
    }

    private static Object[] ask(Context c, String action, byte[] wav, boolean translate, String to, String before, long timeoutMs) {
        Context app = c.getApplicationContext();
        String id;
        synchronized (Gemma.class) {
            id = System.currentTimeMillis() + "-" + (++counter);
        }
        CountDownLatch latch = new CountDownLatch(1);
        waits.put(id, latch);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
        PendingIntent reply = PendingIntent.getBroadcast(app, id.hashCode(),
                new Intent(app, Reply.class).setAction(REPLY).putExtra("id", id), flags);
        Intent i = new Intent(action).setPackage(NIKA).putExtra("id", id).putExtra("reply", reply)
                .putExtra("translate", translate).putExtra("to", to == null ? "uk" : to)
                .putExtra("before", before == null ? "" : before);
        if (wav != null) i.putExtra("wav", wav);
        try {
            app.sendBroadcast(i);
            latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {
        } finally {
            waits.remove(id);
        }
        return answers.remove(id);
    }

    /** Стан Gemma в Ніці: null — готово, інакше пояснення для людини. Не з головного потоку. */
    static String nikaStatus(Context c) {
        if (!nikaInstalled(c)) return "Ніку не встановлено. Виберіть «Gemma в цій програмі» і завантажте модель.";
        Object[] r = ask(c, STATUS, null, false, "", "", 4000);
        if (r == null) return "Ніка не відповіла. Потрібна Ніка 819 або новіша, і Ніка має бути увімкнена.";
        if ((Boolean) r[0]) {
            Journal.add(c, "Gemma в Ніці готова: " + r[1]);
            return null;
        }
        String why = String.valueOf(r[1]);
        if (why.contains("no model")) return "У Ніці не завантажено модель Gemma. Завантажте її в Ніці: Налаштування → Автоматичні описи.";
        if (why.contains("no audio")) return "Бібліотека моделі в Ніці не вміє звук. Потрібна новіша Ніка.";
        return "Gemma в Ніці не готова: " + why;
    }

    /** Переклад (або текст) уривка моделлю Ніки. Не з головного потоку. */
    static String viaNika(Context c, short[] pcm, boolean translate, String to, String before) throws Exception {
        long timeout = warm ? 30000 : 90000;             // перший раз Ніка вантажить модель у пам'ять
        Object[] r = ask(c, AUDIO, Segmenter.wav(pcm), translate, to, before, timeout);
        if (r == null) throw new Exception("Gemma в Ніці не відповіла за " + timeout / 1000 + " с");
        if (!(Boolean) r[0]) {
            String why = String.valueOf(r[1]);
            if (why.equals("busy")) throw new Exception("Gemma в Ніці зайнята, уривок пропущено");
            if (why.contains("no model")) throw new Exception("У Ніці не завантажено модель Gemma");
            throw new Exception("Gemma в Ніці: " + why);
        }
        warm = true;
        return Rec.clean(String.valueOf(r[1]));
    }

    /** Відповідь Ніки. */
    public static class Reply extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            String id = intent.getStringExtra("id");
            if (id == null) return;
            answers.put(id, new Object[]{intent.getBooleanExtra("ok", false), intent.getStringExtra("text")});
            CountDownLatch l = waits.get(id);
            if (l != null) l.countDown();
        }
    }

    // ---------------- 2) Gemma в цій програмі ----------------

    static final class Model {
        final String id, name, url, file;
        final double gb;
        final int minRamGb;

        Model(String id, String name, String url, String file, double gb, int minRamGb) {
            this.id = id;
            this.name = name;
            this.url = url;
            this.file = file;
            this.gb = gb;
            this.minRamGb = minRamGb;
        }
    }

    // Ті самі файли, що в Ніка Translate (litert-community на HuggingFace).
    static final Model[] MODELS = {
            new Model("e2b", "Gemma 4 E2B",
                    "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/"
                            + "3d48132a00cf76de57d926de30f5c5c5ed9b8c0d/gemma-4-E2B-it.litertlm",
                    "gemma-4-E2B-it.litertlm", 2.6, 6),
            new Model("e4b", "Gemma 4 E4B",
                    "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/gemma-4-E4B-it.litertlm",
                    "gemma-4-E4B-it.litertlm", 3.7, 8),
            // Збірка 4: будь-яка модель .litertlm, яку людина завантажила сама (наприклад, новіша чи важча).
            new Model("custom", "Свій файл моделі", null, "custom.litertlm", 0, 0),
    };

    static boolean isCustom(Model m) {
        return "custom".equals(m.id);
    }

    /** Скопіювати вибраний файл моделі в теку програми (LiteRT-LM потрібен звичайний шлях до файла). Не з головного потоку. */
    static void importFile(Context c, Uri uri, java.util.function.IntConsumer pct) throws Exception {
        Model m = MODELS[MODELS.length - 1];
        File f = file(c, m);
        if (f.getParentFile() != null) f.getParentFile().mkdirs();
        GemmaAudio.release();
        Cfg.p(c).edit().remove("gemma_len_custom").apply();
        long total = -1;
        try (android.database.Cursor cur = c.getContentResolver().query(uri, null, null, null, null)) {
            if (cur != null && cur.moveToFirst()) {
                int i = cur.getColumnIndex(android.provider.OpenableColumns.SIZE);
                if (i >= 0) total = cur.getLong(i);
                int n = cur.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (n >= 0) Cfg.put(c, "gemma_custom_name", cur.getString(n));
            }
        } catch (Exception ignored) { }
        File tmp = new File(f.getPath() + ".part");
        try (java.io.InputStream in = c.getContentResolver().openInputStream(uri);
             java.io.OutputStream out = new java.io.FileOutputStream(tmp)) {
            if (in == null) throw new Exception("файл не відкрився");
            byte[] buf = new byte[1 << 20];
            long done = 0;
            int last = -1, n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                done += n;
                int p = total > 0 ? (int) (done * 100 / total) : -1;
                if (p != last && p % 5 == 0) {
                    last = p;
                    pct.accept(p);
                }
            }
        }
        if (tmp.length() < 100_000_000L) {
            tmp.delete();
            throw new Exception("файл замалий для моделі");
        }
        if (f.exists()) f.delete();
        if (!tmp.renameTo(f)) throw new Exception("не вдалося зберегти файл");
        Cfg.p(c).edit().putLong("gemma_len_custom", f.length()).putString("gemma_model", "custom").apply();
        Journal.add(c, "свій файл моделі: " + Cfg.s(c, "gemma_custom_name", "") + ", " + f.length() / 1_000_000 + " МБ");
    }

    static Model selected(Context c) {
        String id = Cfg.s(c, "gemma_model", "e2b");
        for (Model m : MODELS) if (m.id.equals(id)) return m;
        return MODELS[0];
    }

    static File file(Context c, Model m) {
        File dir = c.getExternalFilesDir("models");
        if (dir == null) dir = new File(c.getFilesDir(), "models");
        return new File(dir, m.file);
    }

    static boolean ready(Context c, Model m) {
        File f = file(c, m);
        return f.exists() && downloading(c, m) < 0 && f.length() > 0 && f.length() == Cfg.p(c).getLong("gemma_len_" + m.id, -1);
    }

    static boolean enoughMemory(Context c, Model m) {
        try {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            return mi.totalMem <= 0 || mi.totalMem >= (m.minRamGb * 1024L - 512) * 1024 * 1024;
        } catch (Exception e) {
            return true;
        }
    }

    static long ramGb(Context c) {
        try {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            return Math.round(mi.totalMem / 1024.0 / 1024 / 1024);
        } catch (Exception e) {
            return 0;
        }
    }

    static void download(Context c, Model m) {
        File f = file(c, m);
        if (f.getParentFile() != null) f.getParentFile().mkdirs();
        if (f.exists()) f.delete();
        Cfg.p(c).edit().remove("gemma_len_" + m.id).apply();
        DownloadManager dm = (DownloadManager) c.getSystemService(Context.DOWNLOAD_SERVICE);
        DownloadManager.Request r = new DownloadManager.Request(Uri.parse(m.url))
                .setTitle(m.name)
                .setDescription("Ніка Переклад відео")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                .setDestinationUri(Uri.fromFile(f));
        long id = dm.enqueue(r);
        Cfg.p(c).edit().putLong("gemma_dl_" + m.id, id).apply();
        Journal.add(c, "модель " + m.name + ": почато завантаження");
    }

    /** Відсоток (0..99) або -1, якщо не завантажується. */
    static int downloading(Context c, Model m) {
        long id = Cfg.p(c).getLong("gemma_dl_" + m.id, -1);
        if (id < 0) return -1;
        try {
            DownloadManager dm = (DownloadManager) c.getSystemService(Context.DOWNLOAD_SERVICE);
            try (Cursor cur = dm.query(new DownloadManager.Query().setFilterById(id))) {
                if (cur == null || !cur.moveToFirst()) {
                    Cfg.p(c).edit().remove("gemma_dl_" + m.id).apply();
                    return -1;
                }
                int st = cur.getInt(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
                if (st == DownloadManager.STATUS_SUCCESSFUL || st == DownloadManager.STATUS_FAILED) {
                    android.content.SharedPreferences.Editor e = Cfg.p(c).edit().remove("gemma_dl_" + m.id);
                    if (st == DownloadManager.STATUS_SUCCESSFUL) e.putLong("gemma_len_" + m.id, file(c, m).length());
                    e.apply();
                    Journal.add(c, "модель " + m.name + ": завантаження " + (st == DownloadManager.STATUS_SUCCESSFUL ? "завершено" : "не вдалося"));
                    return -1;
                }
                long done = cur.getLong(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
                long total = cur.getLong(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES));
                if (total <= 0) total = (long) (m.gb * 1e9);
                return (int) Math.max(0, Math.min(99, done * 100 / total));
            }
        } catch (Exception e) {
            return -1;
        }
    }

    static void delete(Context c, Model m) {
        long id = Cfg.p(c).getLong("gemma_dl_" + m.id, -1);
        if (id >= 0) {
            try {
                ((DownloadManager) c.getSystemService(Context.DOWNLOAD_SERVICE)).remove(id);
            } catch (Exception ignored) { }
        }
        Cfg.p(c).edit().remove("gemma_dl_" + m.id).remove("gemma_len_" + m.id).apply();
        GemmaAudio.release();
        file(c, m).delete();
        Journal.add(c, "модель " + m.name + ": видалено");
    }

    /** Стан своєї Gemma: null — готово, інакше пояснення. */
    static String ownStatus(Context c) {
        Model m = selected(c);
        int p = downloading(c, m);
        if (p >= 0) return m.name + " ще завантажується: " + p + "%.";
        if (!ready(c, m)) return "Модель " + m.name + " не завантажена. Налаштування → «Модель Gemma в цій програмі».";
        if (!GemmaAudio.libraryReady()) return "Бібліотека моделі в цій збірці не вміє звук.";
        return null;
    }

    /** Переклад (або текст) уривка своєю моделлю. Не з головного потоку. */
    static String own(Context c, short[] pcm, boolean translate, String to, String before) throws Exception {
        Model m = selected(c);
        if (!ready(c, m)) throw new Exception("Модель " + m.name + " не завантажена");
        String lang = new Locale(to).getDisplayLanguage(Locale.ENGLISH);
        try {
            return Rec.clean(GemmaAudio.run(file(c, m).getPath(), c.getCacheDir().getPath(), Segmenter.wav(pcm),
                    GemmaAudio.prompt(translate, lang.isEmpty() ? to : lang, before), line -> Journal.add(c, line)));
        } catch (java.lang.reflect.InvocationTargetException e) {
            Throwable t = e.getCause() != null ? e.getCause() : e;
            if (t instanceof OutOfMemoryError) GemmaAudio.release();
            throw new Exception("Gemma: " + t.getClass().getSimpleName() + " " + t.getMessage());
        } catch (OutOfMemoryError e) {
            GemmaAudio.release();
            throw new Exception("Gemma: замало пам'яті");
        }
    }
}
