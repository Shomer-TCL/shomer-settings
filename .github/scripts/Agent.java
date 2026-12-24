package com.shomer.test;

import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyEvent;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;

/** Runs inside the emulator as root (app_process) and fetches the check's commands, so that no adb is needed. */
public class Agent {
    private static final File DIR = new File("/data/local/tmp");

    public static void main(String[] args) throws Exception {
        while (true) {
            String id;
            byte[] body;
            try {
                byte[] all = talk("GET /next HTTP/1.0\r\n\r\n", new byte[0]);
                int cut = headEnd(all);
                id = header(new String(all, 0, cut, "ISO-8859-1"), "X-Id: ");
                body = java.util.Arrays.copyOfRange(all, cut, all.length);
            } catch (Exception e) {
                System.out.println(System.currentTimeMillis() + " " + e);
                Thread.sleep(1000);
                continue;
            }
            if (id == null) continue;
            int rc;
            byte[] out;
            try {
                String text = new String(body, "UTF-8");
                if (text.startsWith("PUSH ")) {
                    int line = text.indexOf('\n');
                    int from = text.substring(0, line + 1).getBytes("UTF-8").length;
                    Files.write(new File(text.substring(5, line)).toPath(), java.util.Arrays.copyOfRange(body, from, body.length));
                    out = new byte[0];
                } else if (text.startsWith("PULL ")) {
                    out = Files.readAllBytes(new File(text.substring(5).trim()).toPath());
                } else if (text.startsWith("HOLD ")) {
                    String[] w = text.trim().split(" ");
                    hold(Integer.parseInt(w[1]), Long.parseLong(w[2]));
                    out = new byte[0];
                } else {
                    File cmd = new File(DIR, "agent.cmd"), to = new File(DIR, "agent.out");
                    Files.write(cmd.toPath(), body);
                    Process p = new ProcessBuilder("sh", cmd.getPath()).directory(new File("/")).redirectErrorStream(true)
                            .redirectOutput(to).redirectInput(new File("/dev/null")).start();
                    if (!p.waitFor(240, TimeUnit.SECONDS)) p.destroyForcibly();
                    p.waitFor();
                    out = Files.readAllBytes(to.toPath());
                    rc = p.exitValue();
                    answer(id, rc, out);
                    continue;
                }
                rc = 0;
            } catch (Exception e) {
                rc = 1;
                out = e.toString().getBytes("UTF-8");
            }
            answer(id, rc, out);
        }
    }

    /** One bare key down and, later, its up: Android does not repeat keys that are sent in this way. */
    private static void hold(int code, long ms) throws Exception {
        Class<?> c = Class.forName("android.hardware.input.InputManager");
        Object manager = c.getMethod("getInstance").invoke(null);
        java.lang.reflect.Method send = c.getMethod("injectInputEvent", InputEvent.class, int.class);
        long down = SystemClock.uptimeMillis();
        send.invoke(manager, new KeyEvent(down, down, KeyEvent.ACTION_DOWN, code, 0, 0, -1, 0, 0, InputDevice.SOURCE_KEYBOARD), 2);
        Thread.sleep(ms);
        send.invoke(manager, new KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, 0, 0, -1, 0, 0, InputDevice.SOURCE_KEYBOARD), 2);
    }

    private static void answer(String id, int rc, byte[] out) throws Exception {
        while (true) {
            try {
                byte[] all = talk("POST /done?id=" + id + "&rc=" + rc + " HTTP/1.0\r\nContent-Length: " + out.length + "\r\n\r\n", out);
                if (new String(all, "ISO-8859-1").contains(" 200 ")) return;
            } catch (Exception e) {
                System.out.println(System.currentTimeMillis() + " " + e);
            }
            Thread.sleep(1000);
        }
    }

    private static byte[] talk(String head, byte[] body) throws Exception {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("10.0.2.2", 5701), 10000);
            s.setSoTimeout(60000);
            OutputStream o = s.getOutputStream();
            o.write(head.getBytes("ISO-8859-1"));
            o.write(body);
            o.flush();
            InputStream in = s.getInputStream();
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            byte[] b = new byte[65536];
            for (int n; (n = in.read(b)) > 0; ) all.write(b, 0, n);
            byte[] got = all.toByteArray();
            String h = new String(got, 0, headEnd(got), "ISO-8859-1");
            if (got.length - headEnd(got) != Integer.parseInt(header(h, "Content-Length: "))) throw new java.io.IOException("cut short");
            return got;
        }
    }

    private static int headEnd(byte[] b) throws java.io.IOException {
        for (int i = 3; i < b.length; i++) if (b[i] == '\n' && b[i - 1] == '\r' && b[i - 2] == '\n' && b[i - 3] == '\r') return i + 1;
        throw new java.io.IOException("no answer");
    }

    private static String header(String head, String name) {
        int i = head.indexOf(name);
        return i < 0 ? null : head.substring(i + name.length(), head.indexOf('\r', i));
    }
}
