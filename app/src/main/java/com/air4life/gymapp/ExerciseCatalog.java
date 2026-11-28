package com.air4life.gymapp;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.media.MediaMetadataRetriever;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.regex.Pattern;

final class ExerciseCatalog {
    static final String MACHINES = "Тренажёры";
    private static final String URL_BASE = "https://raw.githubusercontent.com/Air4Life/GymApp/main/catalog/";
    private static final int MAX_FEED_BYTES = 512 * 1024;
    private static final int MAX_IMAGE_BYTES = 256 * 1024;
    private static final int MAX_VIDEO_BYTES = 8 * 1024 * 1024;
    private static final long REFRESH_MS = 60 * 60 * 1000;
    private static final Object FEED_FILE_LOCK = new Object();
    private static final Pattern ID = Pattern.compile("[a-z0-9_]{1,64}");
    private static final Pattern REVISION = Pattern.compile("[a-f0-9]{16}");

    enum Status { READY, UPDATING, OFFLINE, UNAVAILABLE }

    record Exercise(String id, String name, String muscle, String equipment, String equipmentGroup,
                    String description, String keywords, String sponsor,
                    String revision, int durationSeconds, boolean personal) {
        String details() { return muscle + " · " + equipment; }
        boolean bundled() { return !personal && revision.isEmpty(); }
        String mediaName() { return bundled() ? id : id + "-" + revision; }
    }

    private final Context context;
    private final LocalStore store;
    private final ConnectivityManager connectivity;
    private final AtomicFile savedFeed;
    private final File mediaCache;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newFixedThreadPool(2);
    private final Map<String, Exercise> bundled;
    private final Map<String, Exercise> personal = new LinkedHashMap<>();
    private Map<String, Exercise> online = Map.of();
    private Map<String, Exercise> archived = Map.of();
    private String lastFeed = "";
    private Status status = Status.OFFLINE;
    private long lastRefresh;
    private long lastAttempt;
    private boolean refreshing;
    private boolean observing;
    private volatile boolean closed;
    private Runnable changed = () -> {};

    private final ConnectivityManager.NetworkCallback networkCallback = new ConnectivityManager.NetworkCallback() {
        @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities capabilities) {
            connectionChanged();
        }
        @Override public void onLost(Network network) { connectionChanged(); }
    };

    ExerciseCatalog(Context context, LocalStore store) throws IOException {
        this.store = store;
        this.context = context.getApplicationContext();
        connectivity = context.getSystemService(ConnectivityManager.class);
        savedFeed = new AtomicFile(new File(context.getNoBackupFilesDir(), "exercise-catalog.json"));
        mediaCache = new File(context.getCacheDir(), "exercise-media");
        try (InputStream input = context.getAssets().open("exercises/catalog.json")) {
            bundled = parseEntries(new JSONArray(new String(read(input, MAX_FEED_BYTES), StandardCharsets.UTF_8)),
                    false, Set.of());
        } catch (JSONException malformed) {
            throw new IOException("Не удалось открыть каталог", malformed);
        }

        reloadPrivateEntries();

        synchronized (FEED_FILE_LOCK) {
            try (InputStream input = savedFeed.openRead()) {
                byte[] bytes = read(input, MAX_FEED_BYTES);
                online = parseFeed(bytes, bundled.keySet());
                lastFeed = new String(bytes, StandardCharsets.UTF_8);
                lastRefresh = savedFeed.getBaseFile().lastModified();
            } catch (FileNotFoundException absent) {
                // First launch always has the bundled catalog.
            } catch (IOException invalidCache) {
                // A failed or outdated cache must not prevent opening the journal.
            }
        }
    }

    Exercise get(String id) {
        Exercise custom = personal.get(id);
        if (custom != null) return custom;
        Exercise local = bundled.get(id);
        if (local != null) return local;
        Exercise remote = online.get(id);
        return remote != null ? remote : archived.get(id);
    }

    String name(String id) {
        Exercise entry = get(id);
        return entry != null ? entry.name() : id;
    }

    List<Exercise> all() {
        List<Exercise> items = new ArrayList<>(bundled.values());
        items.addAll(online.values());
        for (Exercise exercise : archived.values()) {
            if (!online.containsKey(exercise.id())) items.add(exercise);
        }
        items.addAll(personal.values());
        return items;
    }

    List<Exercise> search(String query, String muscle, String equipment) {
        String[] words = normalize(query).split(" ");
        List<Exercise> found = new ArrayList<>();
        for (Exercise entry : all()) {
            if (!muscle.isEmpty() && !muscle.equals(entry.muscle())) continue;
            if (!equipment.isEmpty() && !equipment.equals(entry.equipment())
                    && !equipment.equals(entry.equipmentGroup())) continue;
            String terms = normalize(entry.name() + " " + entry.details() + " "
                    + entry.equipmentGroup() + " " + entry.keywords());
            boolean matches = true;
            for (String word : words) matches &= terms.contains(word);
            if (matches) found.add(entry);
        }
        return found;
    }

    List<String> equipmentFilters() {
        Set<String> filters = new LinkedHashSet<>();
        filters.add(MACHINES);
        for (Exercise entry : all()) filters.add(entry.equipmentGroup());
        for (Exercise entry : all()) {
            if (entry.equipmentGroup().equals(MACHINES)) filters.add(entry.equipment());
        }
        return new ArrayList<>(filters);
    }

    private static Exercise personalEntry(JSONObject row) {
        return new Exercise(row.optString("id"), row.optString("name"), row.optString("muscle"),
                row.optString("equipment"), row.optString("equipmentGroup"), row.optString("description"),
                "", "", "", 0, true);
    }

    Exercise savePersonal(Exercise current, String name, String muscle, String equipment,
                          String equipmentGroup, String description) throws IOException {
        String id = current == null ? "custom_" + LocalStore.newId().replace("-", "") : current.id();
        JSONObject row = LocalStore.json("id", id, "name", name, "muscle", muscle, "equipment", equipment,
                "equipmentGroup", equipmentGroup, "description", description, "savedAt", System.currentTimeMillis());
        store.savePersonalExercise(row);
        Exercise exercise = personalEntry(row);
        personal.put(id, exercise);
        return exercise;
    }

    void reloadPrivateEntries() {
        personal.clear();
        for (JSONObject row : store.personalExercises()) {
            Exercise exercise = personalEntry(row);
            personal.put(exercise.id(), exercise);
        }
        archived = Map.of();
        String content = store.archivedCatalog();
        if (!content.isEmpty()) {
            try {
                archived = parseFeed(content.getBytes(StandardCharsets.UTF_8), bundled.keySet());
            } catch (IOException invalid) {
                // The journal still has references by stable exercise ID.
            }
        }
    }

    String catalogForBackup() {
        // Keep remote exercise names available after a restore with no network.
        String previous = store.archivedCatalog();
        if (lastFeed.isEmpty()) return previous;
        if (previous.isEmpty() || online.keySet().containsAll(archived.keySet())) return lastFeed;
        try {
            JSONArray current = new JSONObject(lastFeed).getJSONArray("entries");
            JSONArray old = new JSONObject(previous).getJSONArray("entries");
            for (JSONObject row : LocalStore.rows(old)) {
                if (!online.containsKey(row.optString("id"))) current.put(row);
            }
            String merged = LocalStore.json("schema", 1, "entries", current).toString();
            if (current.length() <= 400 && merged.getBytes(StandardCharsets.UTF_8).length <= MAX_FEED_BYTES) return merged;
        } catch (JSONException invalid) {
            return lastFeed;
        }
        return lastFeed;
    }

    int size() { return all().size(); }
    Status status() { return status; }
    void observeChanges(Runnable listener) { changed = listener; }

    void start() {
        if (!observing) {
            connectivity.registerDefaultNetworkCallback(networkCallback, main);
            observing = true;
        }
        connectionChanged();
    }

    void stop() {
        if (observing) {
            connectivity.unregisterNetworkCallback(networkCallback);
            observing = false;
        }
    }

    void close() {
        stop();
        closed = true;
        worker.shutdownNow();
    }

    private void connectionChanged() {
        if (!observing) return;
        if (!hasConnection()) {
            changeStatus(Status.OFFLINE);
            return;
        }
        if (status == Status.OFFLINE) lastAttempt = 0;
        refresh(false);
    }

    void refresh(boolean force) {
        if (closed || refreshing) return;
        if (!hasConnection()) {
            changeStatus(Status.OFFLINE);
            return;
        }
        long now = System.currentTimeMillis();
        if (!force && recent(lastRefresh, now, REFRESH_MS)) {
            changeStatus(Status.READY);
            return;
        }
        if (!force && recent(lastAttempt, now, 30_000)) return;

        lastAttempt = now;
        refreshing = true;
        changeStatus(Status.UPDATING);
        worker.execute(() -> {
            try {
                byte[] bytes;
                HttpURLConnection request = open("feed.json", "application/json");
                try (InputStream input = request.getInputStream()) {
                    bytes = read(input, MAX_FEED_BYTES);
                } finally {
                    request.disconnect();
                }
                Map<String, Exercise> result = parseFeed(bytes, bundled.keySet());
                saveFeed(bytes);
                publish(() -> {
                    refreshing = false;
                    online = result;
                    lastFeed = new String(bytes, StandardCharsets.UTF_8);
                    lastRefresh = System.currentTimeMillis();
                    status = hasConnection() ? Status.READY : Status.OFFLINE;
                    changed.run();
                });
            } catch (IOException error) {
                publish(() -> {
                    refreshing = false;
                    changeStatus(hasConnection() ? Status.UNAVAILABLE : Status.OFFLINE);
                });
            }
        });
    }

    private static boolean recent(long time, long now, long interval) {
        return time > 0 && now >= time && now - time < interval;
    }

    boolean hasConnection() {
        Network network = connectivity.getActiveNetwork();
        NetworkCapabilities caps = network == null ? null : connectivity.getNetworkCapabilities(network);
        return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }

    private void changeStatus(Status value) {
        if (status == value) return;
        status = value;
        changed.run();
    }

    private void publish(Runnable result) {
        main.post(() -> {
            if (!closed) result.run();
        });
    }

    boolean offlineVideo(Exercise exercise) {
        return exercise.bundled() || mediaFile(exercise, ".mp4").isFile();
    }

    void loadPreview(Exercise exercise, Consumer<Drawable> delivered) {
        worker.execute(() -> {
            try {
                BitmapDrawable image;
                if (exercise.bundled()) {
                    try (InputStream input = context.getAssets().open("exercises/" + exercise.id() + ".jpg")) {
                        image = new BitmapDrawable(context.getResources(), BitmapFactory.decodeStream(input));
                    }
                } else {
                    File file = media(exercise, ".jpg", "image/jpeg", MAX_IMAGE_BYTES);
                    image = new BitmapDrawable(context.getResources(), BitmapFactory.decodeFile(file.getPath()));
                }
                publish(() -> delivered.accept(image));
            } catch (IOException ignored) {
                // The description and video action remain available without the preview.
            }
        });
    }

    void loadVideo(Exercise exercise, Consumer<File> delivered, Runnable failed) {
        worker.execute(() -> {
            try {
                File file = media(exercise, ".mp4", "video/mp4", MAX_VIDEO_BYTES);
                publish(() -> delivered.accept(file));
            } catch (IOException error) {
                publish(failed);
            }
        });
    }

    String duration(Exercise exercise) {
        int seconds = exercise.durationSeconds();
        if (exercise.bundled()) {
            try (AssetFileDescriptor file = context.getAssets().openFd("exercises/" + exercise.id() + ".mp4");
                 MediaMetadataRetriever media = new MediaMetadataRetriever()) {
                media.setDataSource(file.getFileDescriptor(), file.getStartOffset(), file.getLength());
                seconds = Math.round(Long.parseLong(media.extractMetadata(
                        MediaMetadataRetriever.METADATA_KEY_DURATION)) / 1000f);
            } catch (IOException | RuntimeException e) {
                return "Видео";
            }
        }
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    private File mediaFile(Exercise exercise, String type) {
        return new File(mediaCache, exercise.mediaName() + type);
    }

    private File media(Exercise exercise, String type, String accept, int maxBytes) throws IOException {
        File target = mediaFile(exercise, type);
        if (target.isFile() && target.length() > 0) return target;
        byte[] bytes;
        if (exercise.bundled()) {
            try (InputStream input = context.getAssets().open("exercises/" + exercise.id() + type)) {
                bytes = read(input, maxBytes);
            }
        } else {
            if (!hasConnection()) throw new IOException("Offline");
            HttpURLConnection request = open("media/" + target.getName(), accept);
            try (InputStream input = request.getInputStream()) {
                bytes = read(input, maxBytes);
            } finally {
                request.disconnect();
            }
            if (type.equals(".mp4") && !matchesRevision(bytes, exercise.revision())) {
                throw new IOException("Unexpected video content");
            }
        }
        if (bytes.length == 0) throw new IOException("Empty media");
        if (!mediaCache.isDirectory() && !mediaCache.mkdirs() && !mediaCache.isDirectory()) {
            throw new IOException("Media cache unavailable");
        }
        File temporary = File.createTempFile("exercise-", ".tmp", mediaCache);
        try {
            Files.write(temporary.toPath(), bytes);
            Files.move(temporary.toPath(), target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary.toPath());
        }
        return target;
    }

    private static boolean matchesRevision(byte[] bytes, String revision) throws IOException {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder prefix = new StringBuilder(16);
            for (int i = 0; i < 8; i++) prefix.append(String.format(Locale.ROOT, "%02x", hash[i] & 0xff));
            return revision.contentEquals(prefix);
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    private static HttpURLConnection open(String relative, String accept) throws IOException {
        HttpURLConnection request = (HttpURLConnection) new URL(URL_BASE + relative).openConnection();
        request.setConnectTimeout(10_000);
        request.setReadTimeout(15_000);
        request.setInstanceFollowRedirects(false);
        request.setRequestProperty("Accept", accept);
        return request;
    }

    private void saveFeed(byte[] data) throws IOException {
        synchronized (FEED_FILE_LOCK) {
            if (closed) return;
            FileOutputStream output = savedFeed.startWrite();
            try {
                output.write(data);
                savedFeed.finishWrite(output);
            } catch (IOException | RuntimeException e) {
                savedFeed.failWrite(output);
                throw e;
            }
        }
    }

    private static byte[] read(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (result.size() + count > limit) throw new IOException("Response too large");
            result.write(buffer, 0, count);
        }
        return result.toByteArray();
    }

    static Map<String, Exercise> parseFeed(byte[] data, Set<String> reserved) throws IOException {
        try {
            JSONObject feed = new JSONObject(new String(data, StandardCharsets.UTF_8));
            if (feed.getInt("schema") != 1) throw new JSONException("Unsupported catalog schema");
            return parseEntries(feed.getJSONArray("entries"), true, reserved);
        } catch (JSONException e) {
            throw new IOException("Неверный формат каталога", e);
        }
    }

    private static Map<String, Exercise> parseEntries(JSONArray entries, boolean remote, Set<String> reserved)
            throws JSONException {
        if (entries.length() == 0 || entries.length() > 400) throw new JSONException("Invalid catalog size");
        Map<String, Exercise> parsed = new LinkedHashMap<>();
        for (int i = 0; i < entries.length(); i++) {
            JSONObject row = entries.getJSONObject(i);
            String id = row.getString("id");
            String revision = remote ? row.getString("mediaRevision") : "";
            int seconds = remote ? row.getInt("durationSeconds") : 0;
            if (!ID.matcher(id).matches() || id.startsWith("custom_") || reserved.contains(id) || parsed.containsKey(id)
                    || (remote && (!REVISION.matcher(revision).matches() || seconds < 1 || seconds > 60))) {
                throw new JSONException("Invalid exercise id or media revision");
            }
            String equipment = label(row, "equipment", 90);
            String group = row.optString("equipmentGroup", equipment);
            String sponsor = switch (row.getString("provider")) {
                case "ymove" -> "YMove";
                case "cc0" -> "Workout Free Videos";
                case "pexels" -> "Pexels";
                default -> throw new JSONException("Unknown exercise media provider");
            };
            parsed.put(id, new Exercise(id, label(row, "name", 120), label(row, "muscle", 60),
                    equipment, group, label(row, "description", 1500), row.optString("keywords"),
                    sponsor, revision, seconds, false));
        }
        return parsed;
    }

    private static String label(JSONObject row, String key, int limit) throws JSONException {
        String value = row.getString(key).trim();
        if (value.isEmpty() || value.length() > limit) throw new JSONException("Invalid " + key);
        return value;
    }

    private static String normalize(String value) {
        return value.toLowerCase(Locale.forLanguageTag("ru")).replace('ё', 'е')
                .replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }
}
