// FILE: src/com/adil/pod/MainActivity.java
package com.adil.pod;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Build;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;

public class MainActivity extends Activity {

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);

        String[] cfg = load();
        pod = new PodView(this);
        setContentView(pod);
        pod.start(new Subsonic(cfg[0], cfg[1], cfg[2]));

        // Android 13+: the lock-screen media widget needs the runtime notification permission
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    private PodView pod;

    @Override public void onBackPressed() {
        pod.menuClick();
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            int dir = (keyCode == KeyEvent.KEYCODE_VOLUME_UP) ? -1 : 1;
            if (pod != null && pod.handleVolumeKey(dir)) return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    /** Config comes from Android/data/com.adil.pod/files/pod.conf (server=, user=, pass=). */
    private String[] load() {
        SharedPreferences sp = getSharedPreferences("pod", MODE_PRIVATE);
        String srv = sp.getString("server", null);
        String usr = sp.getString("user", null);
        String pwd = sp.getString("pass", null);
        if (srv == null || usr == null || pwd == null) {
            try {
                File f = new File(getExternalFilesDir(null), "pod.conf");
                BufferedReader r = new BufferedReader(new FileReader(f));
                String line;
                while ((line = r.readLine()) != null) {
                    int i = line.indexOf('=');
                    if (i < 0) continue;
                    String k = line.substring(0, i).trim();
                    String v = line.substring(i + 1).trim();
                    if (k.equals("server")) srv = v;
                    else if (k.equals("user")) usr = v;
                    else if (k.equals("pass")) pwd = v;
                }
                r.close();
                if (srv != null && usr != null && pwd != null) {
                    sp.edit().putString("server", srv).putString("user", usr)
                            .putString("pass", pwd).apply();
                }
            } catch (Exception ignored) { }
        }
        if (srv == null) srv = "";
        if (usr == null) usr = "";
        if (pwd == null) pwd = "";
        return new String[]{srv, usr, pwd};
    }
}
