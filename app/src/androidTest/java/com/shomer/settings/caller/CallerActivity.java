package com.shomer.settings.caller;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.TextView;

/**
 * Another app (its own package and process) that opens the settings page named in "open" the way
 * "how" says: plain, task (a task of its own) or result. Java, because the test APK has no Kotlin
 * library of its own.
 */
public class CallerActivity extends Activity {
    private TextView text;
    private int results;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        text = new TextView(this);
        text.setText("caller waiting");
        setContentView(text);
        if (state != null) return;
        Intent page = new Intent(getIntent().getStringExtra("open")).setPackage("com.shomer.settings");
        String how = getIntent().getStringExtra("how");
        if ("result".equals(how)) startActivityForResult(page, 7);
        else startActivity("task".equals(how) ? page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) : page);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        results++;
        text.setText("caller result " + result + " for " + request + ", times " + results);
    }
}
