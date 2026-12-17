package com.sbr.interop.fetch;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileWriter;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * One-shot HTTP fetch driven by intent extras, result written to
 * <externalFilesDir>/interop-fetch-result.json for the host
 * harness to poll. Raw socket so DNS resolution goes through the
 * system resolver (VPN DNS hijack) and TCP through the TUN.
 */
public class FetchActivity extends Activity {
    private static final String TAG = "InteropFetch";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent intent = getIntent();
        String host = intent.getStringExtra("host");
        int port = intent.getIntExtra("port", 18080);
        String path = intent.getStringExtra("path");
        String expect = intent.getStringExtra("expect");
        String hostHeader = intent.getStringExtra("hostHeader");
        String nonce = intent.getStringExtra("nonce");
        new Thread(() -> {
            JSONObject result = new JSONObject();
            try {
                result.put("nonce", nonce == null ? "" : nonce);
                InetAddress address = InetAddress.getByName(host);
                result.put("resolved", address.getHostAddress());
                try (Socket socket = new Socket()) {
                    socket.connect(new InetSocketAddress(address, port), 15000);
                    socket.setSoTimeout(15000);
                    result.put("local", String.valueOf(socket.getLocalAddress()));
                    String request = "GET " + path + " HTTP/1.0\r\nHost: "
                            + (hostHeader == null ? host : hostHeader) + "\r\n\r\n";
                    socket.getOutputStream().write(request.getBytes(StandardCharsets.UTF_8));
                    socket.getOutputStream().flush();
                    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                    InputStream in = socket.getInputStream();
                    byte[] chunk = new byte[4096];
                    int n;
                    while ((n = in.read(chunk)) != -1) {
                        buffer.write(chunk, 0, n);
                    }
                    String body = buffer.toString(StandardCharsets.UTF_8.name());
                    result.put("body", body);
                    result.put("ok", expect != null && body.contains(expect));
                }
            } catch (Exception error) {
                try {
                    result.put("ok", false);
                    result.put("error", error.getClass().getSimpleName()
                            + ": " + error.getMessage());
                } catch (Exception ignored) {
                }
            }
            Log.i(TAG, "INTEROP_FETCH_RESULT " + result);
            try {
                File dir = getExternalFilesDir(null);
                if (dir != null) {
                    dir.mkdirs();
                    File tmp = new File(dir, "interop-fetch-result.json.tmp");
                    try (FileWriter writer = new FileWriter(tmp)) {
                        writer.write(result.toString());
                    }
                    tmp.renameTo(new File(dir, "interop-fetch-result.json"));
                }
            } catch (Exception error) {
                Log.e(TAG, "write result failed", error);
            }
            runOnUiThread(this::finish);
        }).start();
    }
}
