package com.termux.app;

import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

import com.termux.R;

/**
 * 内置插件页的宿主：页面内容在 {@link KiluxBuiltinPluginsPanel}，设置页会把它嵌进
 * 「内置插件」分区，从插件页打开时也走同一个面板。
 */
public final class KiluxBuiltinPluginsActivity extends AppCompatActivity {

    private KiluxClient client;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        KiluxTheme.apply(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_kilux_builtin_plugins);
        client = new KiluxClient();
        new KiluxBuiltinPluginsPanel(this, findViewById(android.R.id.content), client).start();
    }

    @Override
    protected void onDestroy() {
        if (client != null) client.shutdown();
        super.onDestroy();
    }
}
