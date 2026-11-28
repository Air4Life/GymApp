package com.air4life.gymapp;

import static com.air4life.gymapp.LocalStore.array;
import static com.air4life.gymapp.LocalStore.json;
import static com.air4life.gymapp.LocalStore.rows;
import static com.air4life.gymapp.LocalStore.set;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigInteger;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.RSAPublicKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** OpenAI's documented OAuth flow for local clients. Requests run on a single worker. */
final class ChatGptClient {
    private static final String AUTH = "https://auth.openai.com";
    private static final String API = "https://api.openai.com/v1";
    private static final String DISCOVERY = AUTH + "/.well-known/openid-configuration";
    private static final String TOKEN_URL = AUTH + "/api/accounts/oauth/token";
    private static final String PLAN_SCOPE = "chatgpt.tokens.use.direct";
    private static final String SCOPES = "openid profile email offline_access resource.invoke " + PLAN_SCOPE;
    private static final String CALLBACK = "/auth/callback";
    private static final String KEY = "GymApp.ChatGPT.1";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int BASE64_URL = Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP;
    private final SharedPreferences prefs;
    private volatile ServerSocket listener;
    private volatile JSONObject credentials;
    private volatile String cacheAccess = "";
    private List<Model> modelCache = List.of();

    record Model(String id, String name) {}
    record Account(String label, boolean planAuthorized) {}
    static final class Failure extends IOException {
        Failure(String message) { super(message); }
    }

    ChatGptClient(Context context) {
        prefs = context.getSharedPreferences("chatgpt_connection", Context.MODE_PRIVATE);
        try {
            String encrypted = prefs.getString("credentials", null);
            if (encrypted != null) credentials = decrypt(encrypted);
        } catch (Exception unreadable) {
            prefs.edit().remove("credentials").apply();
        }
    }

    Account account() {
        JSONObject value = credentials;
        if (value == null || value.optString("access").isEmpty()) return null;
        return new Account(value.optString("label", "ChatGPT"), authorized(value));
    }

    void authorize(Consumer<String> openBrowser) throws Exception {
        String host = prefs.getString("host", "");
        if (host.isEmpty()) {
            host = "urn:uuid:" + UUID.randomUUID();
            if (!prefs.edit().putString("host", host).commit()) {
                throw new Failure("Не удалось сохранить настройки входа.");
            }
        }

        String state = randomToken(), nonce = randomToken(), verifier = randomToken();
        String challenge = encode(MessageDigest.getInstance("SHA-256")
                .digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        JSONObject previous = credentials;
        String clientId = previous == null ? "" : previous.optString("client");
        boolean registration = clientId.isEmpty();

        Uri callback;
        String redirect;
        try (ServerSocket socket = new ServerSocket(0, 3, InetAddress.getByName("127.0.0.1"))) {
            listener = socket;
            socket.setSoTimeout(1000);
            redirect = "http://127.0.0.1:" + socket.getLocalPort() + CALLBACK;
            Uri.Builder query = Uri.parse(AUTH + "/api/accounts/authorize").buildUpon()
                    .appendQueryParameter("client_id", registration ? "dynamic_agent_client" : clientId)
                    .appendQueryParameter("ext_agent_host_id", host)
                    .appendQueryParameter("redirect_uri", redirect)
                    .appendQueryParameter("response_type", "code")
                    .appendQueryParameter("scope", SCOPES)
                    .appendQueryParameter("resource", API)
                    .appendQueryParameter("state", state)
                    .appendQueryParameter("nonce", nonce)
                    .appendQueryParameter("code_challenge_method", "S256")
                    .appendQueryParameter("code_challenge", challenge);
            if (registration) query.appendQueryParameter("agent_name_hint", "GymApp");
            else if (!previous.optString("idToken").isEmpty()) {
                query.appendQueryParameter("id_token_hint", previous.optString("idToken"));
            } else {
                query.appendQueryParameter("login_hint", previous.optString("label"));
            }
            openBrowser.accept(query.build().toString());
            callback = awaitCallback(socket, state);
        } finally {
            listener = null;
        }

        if (callback.getQueryParameter("error") != null) {
            throw new Failure("Доступ к ChatGPT отклонён или недоступен для выбранного аккаунта.");
        }
        String issued = callback.getQueryParameter("client_id");
        if (registration) {
            if (issued == null || issued.isEmpty()) throw new Failure("OpenAI не зарегистрировал приложение.");
            clientId = issued;
        } else if (issued != null && !issued.equals(clientId)) {
            throw new Failure("Не удалось подтвердить регистрацию ChatGPT.");
        }
        String code = callback.getQueryParameter("code");
        if (code == null || code.isEmpty()) throw new Failure("OpenAI не вернул код входа.");
        JSONObject token = postForm(TOKEN_URL, form("grant_type", "authorization_code",
                "client_id", clientId, "code", code, "code_verifier", verifier,
                "redirect_uri", redirect, "resource", API));
        String idToken = token.optString("id_token");
        JSONObject verified = verifyIdToken(idToken, clientId, nonce);
        if (!registration && !verified.optString("sub").equals(previous.optString("subject"))) {
            throw new Failure("Выбран другой аккаунт. Сначала отключи прежний аккаунт.");
        }
        String label = verified.optString("email", verified.optString("name", "ChatGPT"));
        JSONObject next = json("client", clientId, "label", label, "subject", verified.optString("sub"),
                "idToken", idToken);
        saveTokens(next, token, false);
    }

    void cancel() {
        ServerSocket socket = listener;
        if (socket != null) {
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    boolean signOut() throws Exception {
        JSONObject value = credentials;
        boolean revoked = true;
        if (value != null && !value.optString("refresh").isEmpty()) {
            revoked = false;
            for (int attempt = 0; attempt < 2 && !revoked; attempt++) {
                try {
                    String endpoint = authEndpoint(get(DISCOVERY, null).optString("revocation_endpoint"));
                    postForm(endpoint, form("token", value.optString("refresh"),
                            "token_type_hint", "refresh_token", "client_id", value.optString("client")));
                    revoked = true;
                } catch (IOException unavailable) {
                    if (attempt == 0) Thread.sleep(400);
                }
            }
        }
        if (!prefs.edit().remove("credentials").commit()) {
            throw new Failure("Не удалось удалить данные входа с телефона.");
        }
        credentials = null;
        cacheAccess = "";
        modelCache = List.of();
        return revoked;
    }

    List<Model> models() throws Exception {
        String access = access();
        if (access.equals(cacheAccess) && !modelCache.isEmpty()) return modelCache;
        JSONObject response = get(API + "/models", access);
        List<Model> result = new ArrayList<>();
        for (JSONObject row : rows(array(response, "models"))) {
            String slug = row.optString("slug");
            if (!slug.isEmpty() && row.optString("visibility").equals("list")) {
                result.add(new Model(slug, row.optString("display_name", slug)));
            }
        }
        if (result.isEmpty()) throw new Failure("Для этого аккаунта нет доступных моделей ChatGPT.");
        modelCache = List.copyOf(result);
        cacheAccess = access;
        return modelCache;
    }

    String respond(String model, String instructions, String input, JSONObject format) throws Exception {
        String access = access();
        JSONObject body = json("model", model, "store", false, "stream", true,
                "input", new JSONArray().put(json("role", "developer", "content", instructions))
                        .put(json("role", "user", "content", input)));
        if (format != null) set(body, "text", json("format", format));
        HttpURLConnection connection = request(API + "/responses", access, "application/json",
                body.toString().getBytes(StandardCharsets.UTF_8));
        connection.setReadTimeout(90_000);
        try {
            int status = connection.getResponseCode();
            if (status / 100 != 2) throw httpError(status, connection.getErrorStream());
            try (BufferedReader stream = reader(connection.getInputStream())) {
                StringBuilder text = new StringBuilder();
                String line;
                while ((line = stream.readLine()) != null) {
                    if (!line.startsWith("data:")) continue;
                    String value = line.substring(5).trim();
                    if (value.isEmpty() || value.equals("[DONE]")) continue;
                    JSONObject event = new JSONObject(value);
                    switch (event.optString("type")) {
                        case "response.output_text.delta" -> text.append(event.optString("delta"));
                        case "response.completed" -> {
                            if (text.toString().trim().isEmpty()) throw new Failure("ChatGPT не вернул текст.");
                            return text.toString().trim();
                        }
                        case "response.incomplete" -> throw new Failure("Ответ прервался. Попробуй ещё раз.");
                        case "response.failed", "error" -> {
                            JSONObject response = event.optJSONObject("response");
                            JSONObject error = response == null ? null : response.optJSONObject("error");
                            throw responseError(error == null ? event.optString("code") : error.optString("code"));
                        }
                        default -> {}
                    }
                }
                throw new Failure("Связь прервалась до получения ответа ChatGPT.");
            }
        } finally {
            connection.disconnect();
        }
    }

    private String access() throws Exception {
        JSONObject value = credentials;
        if (value == null) throw new Failure("Войди в ChatGPT во вкладке «Тренер».");
        if (!authorized(value)) throw new Failure("Разреши использовать тариф ChatGPT для функций тренера.");
        if (value.optLong("expires") <= System.currentTimeMillis() + 60_000) {
            if (value.optString("refresh").isEmpty()) throw new Failure("Войди в ChatGPT повторно.");
            JSONObject token = postForm(TOKEN_URL, form("grant_type", "refresh_token",
                    "client_id", value.optString("client"), "refresh_token", value.optString("refresh"),
                    "resource", API));
            value = LocalStore.copy(value);
            saveTokens(value, token, true);
            if (!authorized(value)) throw new Failure("Войди повторно и разреши использование тарифа ChatGPT.");
        }
        return value.optString("access");
    }

    private void saveTokens(JSONObject value, JSONObject token, boolean refresh) throws Exception {
        String access = token.optString("access_token");
        if (access.isEmpty()) throw new Failure("OpenAI не выдал разрешение на вход.");
        set(value, "access", access);
        set(value, "scope", token.optString("scope", refresh ? value.optString("scope") : ""));
        set(value, "refresh", token.optString("refresh_token", refresh ? value.optString("refresh") : ""));
        set(value, "expires", System.currentTimeMillis() + token.optLong("expires_in", 0) * 1000);
        if (!prefs.edit().putString("credentials", encrypt(value)).commit()) {
            throw new Failure("Не удалось сохранить подключение на телефоне.");
        }
        credentials = value;
        cacheAccess = "";
    }

    private static boolean authorized(JSONObject value) {
        List<String> scopes = Arrays.asList(value.optString("scope").split("\\s+"));
        return scopes.contains(PLAN_SCOPE) && scopes.contains("resource.invoke");
    }

    private static Uri awaitCallback(ServerSocket listener, String state) throws Exception {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(150);
        while (System.nanoTime() < deadline && !listener.isClosed() && !Thread.currentThread().isInterrupted()) {
            try (Socket socket = listener.accept()) {
                socket.setSoTimeout(1500);
                BufferedReader reader = reader(socket.getInputStream());
                String line = reader.readLine();
                if (line == null || line.length() > 8192 || !line.startsWith("GET ")) continue;
                String[] parts = line.split(" ", 3);
                if (parts.length != 3 || !parts[1].startsWith(CALLBACK + "?")) {
                    reply(socket, 404, "Неизвестная страница.");
                    continue;
                }
                Uri callback = Uri.parse(parts[1]);
                if (!state.equals(callback.getQueryParameter("state"))) {
                    reply(socket, 400, "Эта попытка входа устарела.");
                    continue;
                }
                reply(socket, 200, "Вернись в GymApp, чтобы завершить подключение.");
                return callback;
            } catch (SocketTimeoutException ignored) {
                // Keep waiting until the consent window times out or the user cancels.
            } catch (java.net.SocketException e) {
                if (listener.isClosed()) break;
                throw e;
            }
        }
        if (listener.isClosed() || Thread.currentThread().isInterrupted()) throw new Failure("Вход отменён.");
        throw new Failure("Время ожидания истекло. Запусти вход ещё раз.");
    }

    private static void reply(Socket socket, int status, String message) throws IOException {
        byte[] html = ("<!doctype html><html lang=\"ru\"><meta charset=\"utf-8\"><meta name=\"viewport\" "
                + "content=\"width=device-width, initial-scale=1\"><title>GymApp</title><h1>GymApp</h1><p>"
                + message + "</p></html>").getBytes(StandardCharsets.UTF_8);
        String headers = "HTTP/1.1 " + status + (status == 200 ? " OK" : " Error")
                + "\r\nContent-Type: text/html; charset=utf-8\r\nCache-Control: no-store"
                + "\r\nReferrer-Policy: no-referrer\r\nContent-Length: " + html.length + "\r\nConnection: close\r\n\r\n";
        socket.getOutputStream().write(headers.getBytes(StandardCharsets.US_ASCII));
        socket.getOutputStream().write(html);
        socket.getOutputStream().flush();
    }

    private static JSONObject verifyIdToken(String idToken, String client, String nonce) throws Exception {
        String[] parts = idToken.split("\\.");
        if (parts.length != 3) throw new Failure("OpenAI не вернул подтверждение аккаунта.");
        JSONObject header = new JSONObject(new String(decode(parts[0]), StandardCharsets.UTF_8));
        JSONObject claims = new JSONObject(new String(decode(parts[1]), StandardCharsets.UTF_8));
        if (!header.optString("alg").equals("RS256")) throw new Failure("Подпись аккаунта не поддерживается.");
        String jwks = authEndpoint(get(DISCOVERY, null).optString("jwks_uri"));
        JSONObject keys = get(jwks, null);
        JSONObject key = null;
        for (JSONObject candidate : rows(array(keys, "keys"))) {
            if (candidate.optString("kid").equals(header.optString("kid")) && candidate.optString("kty").equals("RSA")) {
                key = candidate;
                break;
            }
        }
        if (key == null) throw new Failure("Ключ подписи OpenAI не найден.");
        RSAPublicKeySpec spec = new RSAPublicKeySpec(new BigInteger(1, decode(key.getString("n"))),
                new BigInteger(1, decode(key.getString("e"))));
        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initVerify(KeyFactory.getInstance("RSA").generatePublic(spec));
        signature.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        Object audience = claims.opt("aud");
        boolean matchesAudience = client.equals(audience);
        if (audience instanceof JSONArray list) {
            for (int i = 0; i < list.length(); i++) matchesAudience |= client.equals(list.optString(i));
            if (list.length() > 1) matchesAudience &= client.equals(claims.optString("azp"));
        }
        if (!signature.verify(decode(parts[2])) || !claims.optString("iss").equals(AUTH)
                || !matchesAudience || !nonce.equals(claims.optString("nonce"))
                || claims.optLong("exp") * 1000 <= System.currentTimeMillis()
                || claims.optString("sub").isEmpty()) {
            throw new Failure("Не удалось подтвердить аккаунт ChatGPT.");
        }
        return claims;
    }

    private static String authEndpoint(String url) throws Failure {
        Uri uri = Uri.parse(url);
        if (!"https".equals(uri.getScheme()) || !"auth.openai.com".equals(uri.getHost())
                || uri.getPort() != -1 || uri.getUserInfo() != null) {
            throw new Failure("Не удалось подтвердить адрес сервера OpenAI.");
        }
        return url;
    }

    private static HttpURLConnection request(String url, String access, String mediaType, byte[] payload)
            throws IOException {
        HttpURLConnection request = (HttpURLConnection) new URL(url).openConnection();
        request.setInstanceFollowRedirects(false);
        request.setConnectTimeout(15_000);
        request.setReadTimeout(20_000);
        if (access != null) request.setRequestProperty("Authorization", "Bearer " + access);
        if (payload != null) {
            request.setRequestMethod("POST");
            request.setDoOutput(true);
            request.setRequestProperty("Content-Type", mediaType);
            request.setFixedLengthStreamingMode(payload.length);
            try (java.io.OutputStream output = request.getOutputStream()) {
                output.write(payload);
            } catch (IOException e) {
                request.disconnect();
                throw e;
            }
        }
        return request;
    }

    private static JSONObject get(String url, String access) throws Exception {
        return readJson(request(url, access, null, null));
    }

    private static JSONObject postForm(String url, byte[] body) throws Exception {
        return readJson(request(url, null, "application/x-www-form-urlencoded", body));
    }

    private static JSONObject readJson(HttpURLConnection request) throws Exception {
        try {
            int status = request.getResponseCode();
            if (status / 100 != 2) throw httpError(status, request.getErrorStream());
            try (InputStream input = request.getInputStream()) {
                String text = read(input);
                return text.isEmpty() ? new JSONObject() : new JSONObject(text);
            }
        } finally {
            request.disconnect();
        }
    }

    private static Failure httpError(int status, InputStream stream) throws IOException {
        if (stream != null) {
            try (InputStream source = stream) {
                JSONObject result = new JSONObject(read(source));
                JSONObject error = result.optJSONObject("error");
                String code = error == null ? result.optString("error") : error.optString("code");
                if (code.startsWith("subscription_sharing") || code.equals("invalid_grant")) return responseError(code);
            } catch (org.json.JSONException ignored) {}
        }
        return switch (status) {
            case 401 -> new Failure("Доступ истёк. Войди в ChatGPT повторно.");
            case 403 -> new Failure("Этот аккаунт или тариф не даёт доступ к запросам в приложении.");
            case 429 -> new Failure("Лимит ChatGPT исчерпан. Проверь доступный лимит во вкладке «Тренер».");
            default -> new Failure("OpenAI вернул ошибку (" + status + "). Попробуй ещё раз.");
        };
    }

    private static Failure responseError(String code) {
        return switch (code) {
            case "subscription_sharing_usage_limit_exceeded" -> new Failure("Лимит ChatGPT исчерпан. Проверь доступный лимит во вкладке «Тренер».");
            case "subscription_sharing_usage_unavailable" -> new Failure("Лимит ChatGPT временно недоступен. Попробуй позже.");
            case "subscription_sharing_invalid_user", "invalid_grant" -> new Failure("Доступ истёк. Войди в ChatGPT повторно.");
            default -> new Failure("ChatGPT не смог завершить запрос. Попробуй ещё раз.");
        };
    }

    private static BufferedReader reader(InputStream source) {
        return new BufferedReader(new InputStreamReader(source, StandardCharsets.UTF_8));
    }

    private static String read(InputStream source) throws IOException {
        java.io.ByteArrayOutputStream result = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = source.read(buffer)) != -1) {
            if (result.size() + count > 2_000_000) throw new IOException("Response too large");
            result.write(buffer, 0, count);
        }
        return result.toString("UTF-8");
    }

    private static byte[] form(String... fields) {
        Uri.Builder form = new Uri.Builder();
        for (int i = 0; i < fields.length; i += 2) form.appendQueryParameter(fields[i], fields[i + 1]);
        return form.build().getEncodedQuery().getBytes(StandardCharsets.UTF_8);
    }

    private static String randomToken() {
        byte[] value = new byte[32];
        RANDOM.nextBytes(value);
        return encode(value);
    }

    private static String encode(byte[] value) { return Base64.encodeToString(value, BASE64_URL); }
    private static byte[] decode(String value) { return Base64.decode(value, BASE64_URL); }

    private static SecretKey key() throws Exception {
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        if (keyStore.getKey(KEY, null) instanceof SecretKey secret) return secret;
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
        return generator.generateKey();
    }

    private static String encrypt(JSONObject value) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        return encode(cipher.getIV()) + "." + encode(cipher.doFinal(value.toString().getBytes(StandardCharsets.UTF_8)));
    }

    private static JSONObject decrypt(String message) throws Exception {
        String[] parts = message.split("\\.", 2);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, decode(parts[0])));
        return new JSONObject(new String(cipher.doFinal(decode(parts[1])), StandardCharsets.UTF_8));
    }
}
