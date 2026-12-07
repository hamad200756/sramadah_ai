package com.sramadah.ai;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.net.Uri;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

/** Schedules the app's reminders with AlarmManager so they ring even when the app is closed. */
final class Reminders {
    static final String CHANNEL = "sramadah_alerts_v1";
    private static final String PREFS = "reminders";

    private Reminders() { }

    static Uri soundUri(Context c) {
        return Uri.parse("android.resource://" + c.getPackageName() + "/" + R.raw.chime);
    }

    static void ensureChannel(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CHANNEL) != null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL, "التذكيرات والصلاة", NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("تنبيهات المواعيد والمهام وأوقات الصلاة");
        ch.setSound(soundUri(c), new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build());
        ch.enableVibration(true);
        ch.setVibrationPattern(new long[]{0, 250, 150, 250});
        nm.createNotificationChannel(ch);
    }

    /** Replaces every scheduled reminder with the list the page sends. */
    static synchronized void sync(Context c, String json) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        cancelAll(c, p.getString("list", "[]"));
        p.edit().putString("list", json == null ? "[]" : json).apply();
        scheduleAll(c, json);
    }

    /** After a reboot, puts back the reminders that are still in the future. */
    static synchronized void restore(Context c) {
        scheduleAll(c, c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("list", "[]"));
    }

    private static PendingIntent pending(Context c, String id, String title, String body) {
        Intent i = new Intent(c, ReminderReceiver.class);
        i.setData(Uri.parse("sramadah://reminder/" + Uri.encode(id)));
        if (title != null) {
            i.putExtra("title", title);
            i.putExtra("body", body);
            i.putExtra("nid", id.hashCode());
        }
        return PendingIntent.getBroadcast(c, id.hashCode(), i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static void cancelAll(Context c, String json) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        try {
            JSONArray a = new JSONArray(json);
            for (int k = 0; k < a.length(); k++) {
                PendingIntent pi = pending(c, a.getJSONObject(k).optString("id"), null, null);
                am.cancel(pi);
                pi.cancel();
            }
        } catch (Exception ignored) { }
    }

    private static void scheduleAll(Context c, String json) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        long now = System.currentTimeMillis();
        boolean exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms();
        try {
            JSONArray a = new JSONArray(json);
            for (int k = 0; k < a.length(); k++) {
                JSONObject o = a.getJSONObject(k);
                long at = o.optLong("at");
                if (at <= now) continue;
                PendingIntent pi = pending(c, o.optString("id"), o.optString("title"), o.optString("body"));
                if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
                else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            }
        } catch (Exception ignored) { }
    }

    static void show(Context c, int nid, String title, String body) {
        if (Build.VERSION.SDK_INT >= 33
                && c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        ensureChannel(c);
        Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent tap = PendingIntent.getActivity(c, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(c, CHANNEL)
                : new Notification.Builder(c)
                    .setSound(soundUri(c))
                    .setVibrate(new long[]{0, 250, 150, 250})
                    .setPriority(Notification.PRIORITY_HIGH);
        b.setSmallIcon(R.drawable.ic_stat)
                .setColor(0xFF0F6B5C)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .setContentIntent(tap);
        c.getSystemService(NotificationManager.class).notify(nid, b.build());
    }
}
