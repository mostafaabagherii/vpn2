package com.vpnshare;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.*;
import java.net.*;
import java.util.Collections;

public class MainActivity extends Activity {
    private TextView info;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(48, 96, 48, 48);
        info = new TextView(this);
        info.setTextSize(18);
        info.setTextIsSelectable(true);
        info.setTextColor(0xFFC9006B);
        box.setBackgroundColor(0xFFFFE0F2);
        box.addView(info);
        add(box, "شروع", () -> {
            Intent i = new Intent(this, ProxyService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
            show("روشن شد");
        });
        add(box, "توقف", () -> { stopService(new Intent(this, ProxyService.class)); show("خاموش شد"); });
        add(box, "تنظیمات USB tethering", () -> startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS)));
        add(box, "تازه‌سازی آدرس", () -> show(""));
        TextView label = new TextView(this);
        label.setText("پورت پراکسی برنامه VPN (خالی = حالت عادی)");
        box.addView(label);
        EditText port = new EditText(this);
        port.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        int saved = getSharedPreferences("s", 0).getInt("up", 0);
        if (saved > 0) port.setText(String.valueOf(saved));
        box.addView(port);
        add(box, "ذخیره پورت", () -> {
            int p = 0;
            try { p = Integer.parseInt(port.getText().toString().trim()); } catch (NumberFormatException e) { }
            if (p < 0 || p > 65535 || p == 8080) p = 0;
            getSharedPreferences("s", 0).edit().putInt("up", p).apply();
            show(p > 0 ? "پورت ذخیره شد: " + p : "حالت عادی");
        });
        CheckBox http = new CheckBox(this);
        http.setText("پراکسی VPN از نوع HTTP است (نه SOCKS5)");
        http.setChecked(getSharedPreferences("s", 0).getBoolean("http", false));
        http.setOnCheckedChangeListener((v, on) ->
            getSharedPreferences("s", 0).edit().putBoolean("http", on).apply());
        box.addView(http);
        add(box, "تشخیص خودکار پورت", () -> {
            show("در حال جستجو...");
            new Thread(() -> {
                for (int p : new int[]{10808, 10809, 2080, 2081, 12334, 7890, 7891, 1080}) {
                    for (boolean isHttp : new boolean[]{false, true}) {
                        try (java.net.Socket s = new java.net.Socket()) {
                            ProxyService.upstream(s, isHttp, p, "api.ipify.org", 443);
                        } catch (Exception e) { continue; }
                        runOnUiThread(() -> {
                            use(p, isHttp);
                            port.setText(String.valueOf(p));
                            http.setChecked(isHttp);
                            show("پیدا شد: " + p + (isHttp ? " HTTP" : " SOCKS5") + " — حالا تست IP را بزنید");
                        });
                        return;
                    }
                }
                runOnUiThread(() -> show("پورتی پیدا نشد"));
            }).start();
        });
        EditText name = new EditText(this);
        name.setHint("نام VPN برای ذخیره پروفایل");
        box.addView(name);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        add(box, "ذخیره پروفایل", () -> {
            String key = name.getText().toString().trim();
            if (key.isEmpty()) { show("اول نام را بنویسید"); return; }
            int p = 0;
            try { p = Integer.parseInt(port.getText().toString().trim()); } catch (NumberFormatException e) { }
            getSharedPreferences("profiles", 0).edit().putString(key, p + ":" + http.isChecked()).apply();
            recreate();
        });
        box.addView(list);
        for (java.util.Map.Entry<String, ?> entry : getSharedPreferences("profiles", 0).getAll().entrySet()) {
            String[] v = String.valueOf(entry.getValue()).split(":");
            add(list, entry.getKey() + "  (" + v[0] + ")", () -> {
                int p = Integer.parseInt(v[0]);
                boolean isHttp = Boolean.parseBoolean(v[1]);
                use(p, isHttp);
                port.setText(p > 0 ? v[0] : "");
                http.setChecked(isHttp);
                show("انتخاب شد: " + entry.getKey());
            });
        }
        add(box, "تست IP", () -> {
            show("در حال تست...");
            new Thread(() -> {
                String r;
                try {
                    HttpURLConnection h = (HttpURLConnection) new URL("https://api.ipify.org")
                        .openConnection(new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", 8080)));
                    h.setConnectTimeout(15000);
                    h.setReadTimeout(15000);
                    try (java.io.BufferedReader in = new java.io.BufferedReader(
                            new java.io.InputStreamReader(h.getInputStream()))) {
                        r = "IP خروجی: " + in.readLine();
                    }
                } catch (Exception e) { r = "تست ناموفق. اول «شروع» را بزنید. " + e.getMessage(); }
                String result = r;
                runOnUiThread(() -> show(result));
            }).start();
        });
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        scroll.setFillViewport(true);
        setContentView(scroll);
        if (Build.VERSION.SDK_INT >= 33)
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
    }

    @Override protected void onResume() { super.onResume(); show(""); }

    private void use(int p, boolean isHttp) {
        if (p < 0 || p > 65535 || p == 8080) p = 0;
        getSharedPreferences("s", 0).edit().putInt("up", p).putBoolean("http", isHttp).apply();
    }

    private void add(LinearLayout box, String text, Runnable action) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setOnClickListener(v -> action.run());
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
            new int[]{0xFFFF1493, 0xFFFF4FD8});
        bg.setCornerRadius(60);
        btn.setBackground(bg);
        btn.setTextColor(0xFFFFFFFF);
        btn.setTextSize(16);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, 10, 0, 10);
        box.addView(btn, lp);
    }

    private void show(String status) {
        StringBuilder s = new StringBuilder(status + "\n\nدر ویندوز، پراکسی دستی:\nپورت: 8080\nآدرس (USB یا هات‌اسپات):\n");
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces()))
                for (InetAddress a : Collections.list(n.getInetAddresses()))
                    if (a instanceof Inet4Address && a.isSiteLocalAddress() && !n.getName().startsWith("tun")
                            && !n.getName().startsWith("rmnet") && !n.getName().startsWith("ccmni"))
                        s.append(a.getHostAddress()).append("   (").append(n.getName()).append(")\n");
        } catch (Exception e) { s.append(e.getMessage()); }
        info.setText(s);
    }
}
