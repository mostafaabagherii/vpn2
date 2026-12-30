package com.vpnshare;

import android.app.*;
import android.content.Intent;
import android.os.*;
import java.io.*;
import java.net.*;
import java.util.concurrent.*;

public class ProxyService extends Service {
    private ServerSocket server;
    private PowerManager.WakeLock lock;
    private final ExecutorService pool = Executors.newCachedThreadPool();

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        Notification.Builder n;
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("p", "Proxy", NotificationManager.IMPORTANCE_LOW));
            n = new Notification.Builder(this, "p");
        } else n = new Notification.Builder(this);
        startForeground(1, n.setContentTitle("VPN Share Pro روشن است")
            .setSmallIcon(android.R.drawable.stat_sys_upload).build());
        if (server == null) {
            lock = getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vpnshare:proxy");
            lock.acquire();
            try {
                server = new ServerSocket();
                server.setReuseAddress(true);
                server.bind(new InetSocketAddress(8080));
                pool.execute(this::listen);
            } catch (IOException e) { stopSelf(); }
        }
        return START_STICKY;
    }

    private void listen() {
        ServerSocket s = server;
        while (!s.isClosed()) {
            try {
                Socket c = s.accept();
                pool.execute(() -> handle(c));
            } catch (IOException e) { break; }
        }
    }

    // Only local clients (USB, hotspot, adb), never the mobile network
    private boolean allowed(Socket c) throws IOException {
        InetAddress from = c.getInetAddress();
        if (from.isLoopbackAddress()) return true;
        NetworkInterface n = NetworkInterface.getByInetAddress(c.getLocalAddress());
        if (n == null || n.getName().startsWith("rmnet") || n.getName().startsWith("ccmni")) return false;
        return from.isSiteLocalAddress();
    }

    private static String line(InputStream in) throws IOException {
        StringBuilder s = new StringBuilder();
        int b;
        while ((b = in.read()) != -1 && b != '\n') {
            if (b != '\r') s.append((char) b);
            if (s.length() > 16384) throw new IOException("too long");
        }
        return s.toString();
    }

    private void handle(Socket c) {
        try (Socket client = c; Socket remote = new Socket()) {
            if (!allowed(client)) return;
            InputStream in = new BufferedInputStream(client.getInputStream());
            OutputStream out = client.getOutputStream();
            String[] req = line(in).split(" ");
            if (req.length < 3) return;
            boolean tunnel = req[0].equalsIgnoreCase("CONNECT");
            URI u = URI.create(tunnel ? "https://" + req[1] : req[1]);
            if (u.getHost() == null) return;
            int port = u.getPort() != -1 ? u.getPort() : (tunnel ? 443 : 80);
            StringBuilder head = new StringBuilder();
            for (String h = line(in); !h.isEmpty(); h = line(in)) {
                String low = h.toLowerCase(java.util.Locale.ROOT);
                if (!low.startsWith("proxy-") && !low.startsWith("connection:"))
                    head.append(h).append("\r\n");
            }
            int up5 = getSharedPreferences("s", 0).getInt("up", 0);
            if (up5 > 0) upstream(remote, getSharedPreferences("s", 0).getBoolean("http", false),
                up5, u.getHost(), port);
            else remote.connect(new InetSocketAddress(u.getHost(), port), 20000);
            remote.setTcpNoDelay(true);
            client.setTcpNoDelay(true);
            OutputStream up = remote.getOutputStream();
            if (tunnel) {
                out.write("HTTP/1.1 200 Connection Established\r\n\r\n".getBytes("ISO-8859-1"));
            } else {
                String path = u.getRawPath().isEmpty() ? "/" : u.getRawPath();
                if (u.getRawQuery() != null) path += "?" + u.getRawQuery();
                up.write((req[0] + " " + path + " " + req[2] + "\r\n" + head
                    + "Connection: close\r\n\r\n").getBytes("ISO-8859-1"));
            }
            pool.execute(() -> {
                try { pipe(in, up); remote.shutdownOutput(); } catch (IOException ignored) { }
            });
            pipe(remote.getInputStream(), out);
        } catch (Exception ignored) { }
    }

    static void upstream(Socket s, boolean http, int proxyPort, String host, int port) throws IOException {
        if (!http) { socks(s, proxyPort, host, port); return; }
        s.connect(new InetSocketAddress("127.0.0.1", proxyPort), 5000);
        s.setSoTimeout(20000);
        String target = (host.contains(":") && !host.startsWith("[") ? "[" + host + "]" : host) + ":" + port;
        s.getOutputStream().write(("CONNECT " + target + " HTTP/1.1\r\nHost: " + target
            + "\r\n\r\n").getBytes("ISO-8859-1"));
        InputStream in = s.getInputStream();
        if (!line(in).contains(" 200")) throw new IOException("http proxy refused");
        while (!line(in).isEmpty()) { }
        s.setSoTimeout(0);
    }

    // SOCKS5 without authentication; the VPN app resolves the host name
    private static void socks(Socket s, int proxyPort, String host, int port) throws IOException {
        s.connect(new InetSocketAddress("127.0.0.1", proxyPort), 5000);
        s.setSoTimeout(20000);
        DataInputStream in = new DataInputStream(s.getInputStream());
        OutputStream out = s.getOutputStream();
        out.write(new byte[]{5, 1, 0});
        if (in.readByte() != 5 || in.readByte() != 0) throw new IOException("socks auth");
        byte[] h = host.replace("[", "").replace("]", "").getBytes("ISO-8859-1");
        ByteArrayOutputStream r = new ByteArrayOutputStream();
        r.write(new byte[]{5, 1, 0, 3, (byte) h.length});
        r.write(h);
        r.write(port >> 8);
        r.write(port);
        out.write(r.toByteArray());
        byte[] head = new byte[4];
        in.readFully(head);
        if (head[1] != 0) throw new IOException("socks connect");
        int len = head[3] == 1 ? 4 : head[3] == 4 ? 16 : in.readUnsignedByte();
        in.readFully(new byte[len + 2]);
        s.setSoTimeout(0);
    }

    private static void pipe(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[65536];
        for (int n; (n = in.read(buf)) != -1; ) { out.write(buf, 0, n); out.flush(); }
    }

    @Override public void onDestroy() {
        try { if (server != null) server.close(); } catch (IOException ignored) { }
        if (lock != null && lock.isHeld()) lock.release();
        pool.shutdownNow();
    }
}
