package ua.nika.vidtrans;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.widget.Toast;

/** відповідь установника Android на оновлення (підтвердити, встановлено, помилка). */
public class UpdateReceiver extends BroadcastReceiver {
    static final String ACTION = "ua.nika.vidtrans.UPDATE_STATUS";

    @Override
    public void onReceive(Context c, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    c.startActivity(confirm);
                } catch (Exception e) {
                    Journal.add(c, "оновлення: вікно підтвердження не відкрилось " + e);
                }
            }
            return;
        }
        if (status == PackageInstaller.STATUS_SUCCESS) {
            Journal.add(c, "оновлення: встановлено");
            return;
        }
        String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        Journal.add(c, "оновлення: установник відповів " + status + " " + msg);
        // скасовано друге встановлення, а ця збірка вже нова — нічого не казати.
        if (status == PackageInstaller.STATUS_FAILURE_ABORTED && BuildConfig.VERSION_CODE >= intent.getIntExtra("target", Integer.MAX_VALUE)) {
            return;
        }
        if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
            Toast.makeText(c, "Оновлення не встановлено: його скасовано. Натисніть «Перевірити оновлення зараз» і у вікні Android виберіть «Оновити» або «Встановити».", Toast.LENGTH_LONG).show();
        } else {
            Toast.makeText(c, String.format("Оновлення не вдалося: %1$s", String.valueOf(msg)), Toast.LENGTH_LONG).show();
        }
    }
}
