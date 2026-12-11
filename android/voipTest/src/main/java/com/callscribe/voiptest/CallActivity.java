package com.callscribe.voiptest;

import android.app.Activity;
import android.os.Bundle;
import android.content.Intent;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** This separate debug APK is never included in CallScribe's production APK. */
public final class CallActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(32, 64, 32, 32);
        TextView title = new TextView(this);
        title.setText("VoIP call test"); title.setTextSize(28); layout.addView(title);
        for (String label : new String[]{"Mute", "End call", "Minimise"}) {
            Button button = new Button(this); button.setText(label); button.setContentDescription(label);
            button.setOnClickListener(v -> {
                if (label.equals("End call")) stopService(new Intent(this, CallService.class));
                if (label.equals("Minimise")) startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME));
            });
            layout.addView(button);
        }
        setContentView(layout);
    }
    @Override public void onPostResume() {
        super.onPostResume();
        if (getIntent().getBooleanExtra("start_call", true)) {
            getIntent().putExtra("start_call", false);
            startForegroundService(new Intent(this, CallService.class));
        }
    }
}
