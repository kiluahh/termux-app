package com.termux.app;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;

/** Transparent permission step used by {@code termux-setup-storage} from the agent. */
public class KiluxStorageSetupActivity extends Activity {

    private static final int REQUEST_STORAGE = 9001;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= 23
            && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{
                Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            }, REQUEST_STORAGE);
        } else {
            finishSetup();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode != REQUEST_STORAGE) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            finishSetup();
        } else {
            Toast.makeText(this, "未授予存储权限，无法创建 ~/storage", Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    private void finishSetup() {
        TermuxInstaller.setupStorageSymlinks(this);
        Toast.makeText(this, "存储已设置：~/storage/downloads 等", Toast.LENGTH_SHORT).show();
        finish();
    }
}
