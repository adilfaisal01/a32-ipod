// FILE: src/com/adil/pod/MainActivity.java
package com.adil.pod;

import android.Manifest;
import android.app.Activity;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;

public class MainActivity extends Activity {

    private PodView pod;
    private boolean started;

    @SuppressWarnings("deprecation") // legacy fullscreen flags: minSdk 21 has no WindowInsetsController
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

        pod = new PodView(this);
        String[] cfg = load();
        if (cfg[0].isEmpty() || cfg[1].isEmpty()) {
            showSetup();                       // first run: type the server in, no adb needed
        } else {
            setContentView(pod);
            startPod(cfg);
        }

        // Android 13+: the lock-screen media widget needs the runtime notification permission
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    private void startPod(String[] cfg) {
        started = true;
        pod.start(new Subsonic(cfg[0], cfg[1], cfg[2]));
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        if (started) pod.menuClick();
        else super.onBackPressed();
    }

    @Override protected void onPause() {
        super.onPause();
        if (started && pod != null) pod.saveStateNow();
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (started && (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            int dir = (keyCode == KeyEvent.KEYCODE_VOLUME_UP) ? -1 : 1;
            if (pod != null && pod.handleVolumeKey(dir)) return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    // ---------------- first-run setup form ----------------

    void showSetup() {
        started = false;
        int dp = (int) getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(0xFF000000);
        box.setPadding(24 * dp, 32 * dp, 24 * dp, 24 * dp);

        TextView title = new TextView(this);
        title.setText("Pod — connect to your music server\n(Subsonic / Navidrome)");
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(20);
        title.setPadding(0, 0, 0, 16 * dp);
        box.addView(title);

        final EditText srv = field("Server URL — e.g. http://192.168.1.10:4533", false);
        final EditText usr = field("Username", false);
        final EditText pwd = field("Password", true);
        box.addView(srv);
        box.addView(usr);
        box.addView(pwd);

        Button go = new Button(this);
        go.setText("Save & start");
        go.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String s = srv.getText().toString().trim();
                String u = usr.getText().toString().trim();
                if (s.isEmpty() || u.isEmpty()) return;
                if (!s.startsWith("http://") && !s.startsWith("https://")) s = "http://" + s;
                String[] cfg = new String[]{s, u, pwd.getText().toString()};
                save(cfg);
                setContentView(pod);
                startPod(cfg);
            }
        });
        box.addView(go);

        ScrollView sc = new ScrollView(this);
        sc.setBackgroundColor(0xFF000000);
        sc.setFillViewport(true);
        sc.addView(box);
        setContentView(sc);
        srv.requestFocus();
    }

    private EditText field(String hint, boolean password) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(0xFF888888);
        e.setTextColor(0xFFFFFFFF);
        e.setTextSize(16);
        e.setSingleLine(true);
        if (password) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return e;
    }

    // ---------------- config ----------------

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

    /** Save from the setup form: SharedPreferences + pod.conf on external files dir. */
    private void save(String[] cfg) {
        getSharedPreferences("pod", MODE_PRIVATE).edit()
                .putString("server", cfg[0]).putString("user", cfg[1]).putString("pass", cfg[2]).apply();
        try {
            File f = new File(getExternalFilesDir(null), "pod.conf");
            FileWriter w = new FileWriter(f);
            w.write("server=" + cfg[0] + "\nuser=" + cfg[1] + "\npass=" + cfg[2] + "\n");
            w.close();
        } catch (Exception ignored) { }
    }
}
