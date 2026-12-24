package app.retroradio;

import android.content.Context;
import android.net.Uri;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** JSON client for the playlist hosting API. Handles InfinityFree's cookie challenge. */
final class PlaylistApi {
    private static final int MAX_RESPONSE = 2_000_000;
    private static final long COOKIE_LIFETIME_MS = 5L * 60L * 60L * 1000L;
    private static final Pattern CHALLENGE_A = Pattern.compile("a=toNumbers\\([\"']([0-9a-fA-F]+)[\"']\\)");
    private static final Pattern CHALLENGE_B = Pattern.compile("b=toNumbers\\([\"']([0-9a-fA-F]+)[\"']\\)");
    private static final Pattern CHALLENGE_C = Pattern.compile("c=toNumbers\\([\"']([0-9a-fA-F]+)[\"']\\)");
    private static final Object LOCK = new Object();
    private static String testCookie = "";
    private static long testCookieExpires;

    private PlaylistApi() {}

    static final class ApiException extends Exception {
        final String code;
        final int status;

        ApiException(String code, int status) {
            super(code);
            this.code = code;
            this.status = status;
        }
    }

    static JSONObject get(Context context, String action, String queryName, String queryValue)
            throws ApiException {
        Uri.Builder builder = base(action);
        if (queryName != null && queryValue != null && !queryValue.isEmpty()) {
            builder.appendQueryParameter(queryName, queryValue);
        }
        return request(context, "GET", builder.build().toString(), null, "");
    }

    static JSONObject post(Context context, String action, JSONObject body, String ownerToken)
            throws ApiException {
        byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
        return request(context, "POST", base(action).build().toString(), bytes, ownerToken);
    }

    private static Uri.Builder base(String action) {
        String configured = BuildConfig.COMMUNITY_API_URL;
        if (configured == null || configured.isEmpty()) {
            configured = "https://retroradio.ifree.page/api/index.php";
        }
        Uri.Builder builder = Uri.parse(configured).buildUpon();
        builder.appendQueryParameter("action", action);
        return builder;
    }

    private static JSONObject request(Context context, String method, String url, byte[] body, String ownerToken)
            throws ApiException {
        synchronized (LOCK) {
            String failure = "network";
            int failures = 0;
            for (int attempt = 0; attempt < 4; attempt++) {
                try {
                    HttpURLConnection connection = IndexTls.open(context, new URL(url));
                    try {
                        connection.setConnectTimeout(8000);
                        connection.setReadTimeout(12000);
                        connection.setRequestMethod(method);
                        connection.setRequestProperty("Accept", "application/json");
                        if (ownerToken != null && !ownerToken.isEmpty()) {
                            connection.setRequestProperty("X-Owner-Token", ownerToken);
                        }
                        if (testCookie.isEmpty() || System.currentTimeMillis() >= testCookieExpires) {
                            testCookie = "";
                        } else {
                            connection.setRequestProperty("Cookie", "__test=" + testCookie);
                        }
                        if (body != null) {
                            connection.setDoOutput(true);
                            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                            connection.setFixedLengthStreamingMode(body.length);
                            try (OutputStream out = connection.getOutputStream()) {
                                out.write(body);
                            }
                        }
                        int status = connection.getResponseCode();
                        InputStream stream = status >= 200 && status < 300
                                ? connection.getInputStream() : connection.getErrorStream();
                        String response = stream == null ? "" : read(stream);
                        if (looksLikeChallenge(response)) {
                            if (attempt == 3) break;
                            testCookie = solveChallenge(response);
                            testCookieExpires = System.currentTimeMillis() + COOKIE_LIFETIME_MS;
                            continue;
                        }
                        return parse(status, response);
                    } finally {
                        connection.disconnect();
                    }
                } catch (ApiException error) {
                    throw error;
                } catch (Exception error) {
                    failures++;
                    failure = error instanceof IOException || error instanceof java.net.SocketTimeoutException
                            ? "network" : "server";
                    if (failures >= 2) break;
                }
            }
            throw new ApiException(failure, 0);
        }
    }

    private static String read(InputStream stream) throws IOException {
        try (InputStream in = stream) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) {
                if (out.size() + count > MAX_RESPONSE) throw new IOException("Response too large");
                out.write(buffer, 0, count);
            }
            return out.toString("UTF-8");
        }
    }

    private static JSONObject parse(int status, String response) throws ApiException {
        JSONObject parsed;
        try {
            parsed = new JSONObject(response);
        } catch (JSONException error) {
            throw new ApiException(status >= 500 ? "server" : "server", status);
        }
        if (status < 200 || status >= 300) {
            throw new ApiException(parsed.optString("error", "server"), status);
        }
        return parsed;
    }

    private static boolean looksLikeChallenge(String response) {
        return response != null && response.contains("toNumbers(") && response.contains("a=toNumbers");
    }

    private static String solveChallenge(String html) throws Exception {
        Matcher a = CHALLENGE_A.matcher(html);
        Matcher b = CHALLENGE_B.matcher(html);
        Matcher c = CHALLENGE_C.matcher(html);
        if (!a.find() || !b.find() || !c.find()) throw new IOException("Challenge format");
        byte[] key = hexBytes(a.group(1));
        byte[] iv = hexBytes(b.group(1));
        byte[] encrypted = hexBytes(c.group(1));
        Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        byte[] plain = cipher.doFinal(encrypted);
        StringBuilder out = new StringBuilder(plain.length * 2);
        for (byte value : plain) out.append(String.format("%02x", value & 0xff));
        return out.toString();
    }

    private static byte[] hexBytes(String hex) {
        byte[] result = new byte[hex.length() / 2];
        for (int i = 0; i < result.length; i++) {
            result[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return result;
    }
}
