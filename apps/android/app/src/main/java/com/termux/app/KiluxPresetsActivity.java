package com.termux.app;

import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

import com.termux.R;

/**
 * Agent 预设页的宿主：页面内容在 {@link KiluxPresetsPanel}，设置页会把它嵌进
 * 「Agent 预设」分区，独立打开时也走同一个面板。
 */
public final class KiluxPresetsActivity extends AppCompatActivity {

    private KiluxClient client;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        KiluxTheme.apply(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_kilux_presets);
        client = new KiluxClient();
        new KiluxPresetsPanel(this, findViewById(android.R.id.content), client).start();
    }

    @Override
    protected void onDestroy() {
        if (client != null) client.shutdown();
        super.onDestroy();
    }
}
