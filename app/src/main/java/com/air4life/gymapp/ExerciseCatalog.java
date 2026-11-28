package com.air4life.gymapp;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Drawable;
import android.media.MediaMetadataRetriever;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class ExerciseCatalog {
    record Exercise(String id, String name, String muscle, String equipment, String description,
                    String sponsor, String source) {
        String details() { return muscle + " · " + equipment; }
        String media() { return "exercises/" + id + ".mp4"; }
    }

    private final Context context;
    private final Map<String, Exercise> exercises = new LinkedHashMap<>();

    ExerciseCatalog(Context context) throws IOException {
        this.context = context;
        try (InputStream input = context.getAssets().open("exercises/catalog.json")) {
            java.io.ByteArrayOutputStream data = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int bytes;
            while ((bytes = input.read(buffer)) != -1) data.write(buffer, 0, bytes);
            JSONArray catalog = new JSONArray(data.toString("UTF-8"));
            for (JSONObject row : LocalStore.rows(catalog)) {
                Exercise entry = new Exercise(row.getString("id"), row.getString("name"),
                        row.getString("muscle"), row.getString("equipment"), row.getString("description"),
                        row.getString("provider").equals("ymove") ? "YMove" : "Workout Free Videos",
                        row.getString("source"));
                exercises.put(entry.id(), entry);
            }
        } catch (JSONException malformed) {
            throw new IOException("Не удалось открыть каталог", malformed);
        }
    }

    Exercise get(String id) { return exercises.get(id); }

    String name(String id) {
        Exercise entry = get(id);
        return entry != null ? entry.name() : id;
    }

    List<Exercise> all() { return new ArrayList<>(exercises.values()); }

    List<Exercise> search(String query, String muscle) {
        String needle = normalize(query.trim());
        return exercises.values().stream()
                .filter(e -> muscle.isEmpty() || e.muscle().equals(muscle))
                .filter(e -> normalize(e.name() + " " + e.details()).contains(needle))
                .collect(java.util.stream.Collectors.toList());
    }

    private static String normalize(String value) {
        return value.toLowerCase(Locale.forLanguageTag("ru")).replace('ё', 'е');
    }

    Drawable preview(Exercise exercise) {
        try (InputStream input = context.getAssets().open("exercises/" + exercise.id() + ".jpg")) {
            return new android.graphics.drawable.BitmapDrawable(context.getResources(), BitmapFactory.decodeStream(input));
        } catch (IOException e) {
            return null;
        }
    }

    String duration(Exercise exercise) {
        try (AssetFileDescriptor file = context.getAssets().openFd(exercise.media());
             MediaMetadataRetriever media = new MediaMetadataRetriever()) {
            media.setDataSource(file.getFileDescriptor(), file.getStartOffset(), file.getLength());
            long seconds = Math.round(Long.parseLong(media.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION)) / 1000f);
            return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
        } catch (IOException | RuntimeException e) {
            return "Видео";
        }
    }
}
