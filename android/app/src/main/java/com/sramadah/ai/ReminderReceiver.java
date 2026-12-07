package com.sramadah.ai;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class ReminderReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        String title = i.getStringExtra("title");
        if (title == null) return;
        Reminders.show(c, i.getIntExtra("nid", 1), title, i.getStringExtra("body"));
    }
}
