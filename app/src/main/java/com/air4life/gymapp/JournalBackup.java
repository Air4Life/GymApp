package com.air4life.gymapp;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Base64;
import java.util.Iterator;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

final class JournalBackup {
    private static final byte[] AUTHENTICATION = "GymApp backup v1".getBytes(StandardCharsets.UTF_8);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int LIMIT = 32 * 1024 * 1024;
    private static final int ITERATIONS = 600_000;

    static byte[] encode(JSONObject journal, char[] password) throws IOException {
        JSONObject archive = LocalStore.json("format", "gymapp-backup", "version", 1,
                "createdAt", java.time.Instant.now().toString(), "encrypted", password.length > 0);
        try {
            if (password.length == 0) {
                LocalStore.set(archive, "journal", journal);
            } else {
                byte[] salt = random(16);
                byte[] iv = random(12);
                byte[] ciphertext = cipher(Cipher.ENCRYPT_MODE, password, salt, iv,
                        journal.toString().getBytes(StandardCharsets.UTF_8));
                Base64.Encoder base64 = Base64.getEncoder();
                LocalStore.set(archive, "salt", base64.encodeToString(salt));
                LocalStore.set(archive, "iv", base64.encodeToString(iv));
                LocalStore.set(archive, "ciphertext", base64.encodeToString(ciphertext));
            }
            byte[] data = archive.toString().getBytes(StandardCharsets.UTF_8);
            if (data.length > LIMIT) throw new IOException("Файл превышает 32 МБ.");
            return data;
        } catch (GeneralSecurityException error) {
            throw new IOException("Не удалось защитить файл паролем.", error);
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    static JSONObject read(InputStream input) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        for (int count; (count = input.read(chunk)) != -1;) {
            if (buffer.size() + count > LIMIT) throw new IOException("Файл превышает 32 МБ.");
            buffer.write(chunk, 0, count);
        }
        try {
            JSONObject archive = new JSONObject(buffer.toString("UTF-8"));
            if (!archive.getString("format").equals("gymapp-backup") || archive.getInt("version") != 1) {
                throw new JSONException("Unsupported format");
            }
            archive.getBoolean("encrypted");
            return archive;
        } catch (JSONException failure) {
            throw new IOException("Этот файл не распознан как резервная копия GymApp.", failure);
        }
    }

    static JSONObject decode(JSONObject archive, char[] password) throws IOException {
        JSONObject journal;
        try {
            if (archive.getBoolean("encrypted")) {
                Base64.Decoder base64 = Base64.getDecoder();
                byte[] salt = base64.decode(archive.getString("salt"));
                byte[] iv = base64.decode(archive.getString("iv"));
                if (salt.length != 16 || iv.length != 12) throw new JSONException("Invalid metadata");
                byte[] content = cipher(Cipher.DECRYPT_MODE, password, salt, iv,
                        base64.decode(archive.getString("ciphertext")));
                journal = new JSONObject(new String(content, StandardCharsets.UTF_8));
            } else {
                journal = archive.getJSONObject("journal");
            }
        } catch (GeneralSecurityException error) {
            throw new IOException("Неверный пароль или повреждённая копия.", error);
        } catch (JSONException | IllegalArgumentException error) {
            throw new IOException("Файл резервной копии повреждён.", error);
        } finally {
            Arrays.fill(password, '\0');
        }
        validate(journal);
        return journal;
    }

    private static byte[] random(int length) {
        byte[] result = new byte[length];
        RANDOM.nextBytes(result);
        return result;
    }

    private static byte[] cipher(int mode, char[] password, byte[] salt, byte[] iv, byte[] data)
            throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(password, salt, ITERATIONS, 256);
        byte[] key;
        try {
            key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } finally {
            spec.clearPassword();
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
            cipher.updateAAD(AUTHENTICATION);
            return cipher.doFinal(data);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    private static void validate(JSONObject journal) throws IOException {
        try {
            if (journal.optInt("version", 1) != 1) throw new JSONException("Journal version");
            for (String section : new String[] {"plans", "workouts", "measurements", "analysis",
                    "personalExercises", "nutrition", "mealTemplates", "machines", "exerciseMachines"}) {
                if (!journal.has(section)) continue;
                JSONObject index = journal.getJSONObject(section);
                for (Iterator<String> ids = index.keys(); ids.hasNext();) {
                    String id = ids.next();
                    if (section.equals("exerciseMachines")) {
                        String machine = index.getString(id);
                        if (!journal.has("machines") || !journal.getJSONObject("machines").has(machine)) {
                            throw new JSONException("Missing machine");
                        }
                        continue;
                    }
                    JSONObject row = index.getJSONObject(id);
                    switch (section) {
                        case "plans" -> {
                            LocalDate.parse(id);
                            validateExercises(row, false);
                        }
                        case "workouts" -> {
                            idMatches(id, row);
                            LocalDate.parse(row.getString("date"));
                            validateExercises(row, true);
                        }
                        case "measurements" -> {
                            idMatches(id, row);
                            LocalDate.parse(row.getString("date"));
                            for (String field : new String[] {"height", "weight", "waist", "chest", "hips", "arm", "thigh"}) {
                                if (row.has(field) && !Double.isFinite(row.getDouble(field))) throw new JSONException("Invalid measurement");
                            }
                        }
                        case "nutrition" -> {
                            idMatches(id, row);
                            validateNutrition(row);
                        }
                        case "mealTemplates" -> {
                            idMatches(id, row);
                            JSONArray items = row.getJSONArray("items");
                            for (int i = 0; i < items.length(); i++) {
                                if (validateNutrition(items.getJSONObject(i)).kind() != NutritionEntry.Kind.FOOD) {
                                    throw new JSONException("Invalid meal template");
                                }
                            }
                        }
                        case "personalExercises", "machines" -> idMatches(id, row);
                        default -> { }
                    }
                }
            }
            for (String key : new String[] {"active", "retro"}) {
                if (!journal.has(key)) continue;
                JSONObject draft = journal.getJSONObject(key);
                LocalDate.parse(draft.getString("date"));
                validateExercises(draft, true);
            }
            if (journal.has("energyProfile")) LocalDate.parse(journal.getJSONObject("energyProfile").getString("birthDate"));
            if (journal.has("trainingCycle")) {
                JSONObject cycle = journal.getJSONObject("trainingCycle");
                JSONArray plans = cycle.getJSONArray("plans");
                if (plans.length() == 0 || cycle.getInt("next") < 0) throw new JSONException("Invalid cycle");
                for (int i = 0; i < plans.length(); i++) validateExercises(plans.getJSONObject(i), false);
            }
            String archived = journal.optString("archivedCatalog");
            if (!archived.isEmpty()) ExerciseCatalog.parseFeed(archived.getBytes(StandardCharsets.UTF_8), java.util.Set.of());
        } catch (JSONException | RuntimeException error) {
            throw new IOException("Записи в копии повреждены или несовместимы.", error);
        }
    }

    private static void idMatches(String id, JSONObject row) throws JSONException {
        if (id.isEmpty() || !id.equals(row.getString("id"))) throw new JSONException("Invalid entry identity");
    }

    private static NutritionEntry validateNutrition(JSONObject row) throws JSONException {
        NutritionEntry entry = NutritionEntry.fromJson(row);
        if (!Double.isFinite(entry.amount()) || entry.amount() <= 0
                || !Double.isFinite(entry.calories())
                || (entry.energy() != null && entry.energy() < 0)) throw new JSONException("Invalid nutrition quantity");
        return entry;
    }

    private static void validateExercises(JSONObject row, boolean performed) throws JSONException {
        if (row.has("cardio")) {
            JSONArray cardio = row.getJSONArray("cardio");
            for (int i = 0; i < cardio.length(); i++) {
                CardioEntry entry = CardioEntry.of(cardio.getJSONObject(i));
                if (!Double.isFinite(entry.minutes()) || entry.minutes() <= 0) throw new JSONException("Invalid cardio");
            }
        }
        JSONArray entries = row.getJSONArray("exercises");
        for (int i = 0; i < entries.length(); i++) {
            JSONObject exercise = entries.getJSONObject(i);
            if (exercise.getString("id").isEmpty()) throw new JSONException("Missing exercise");
            if (performed) {
                JSONArray sets = exercise.getJSONArray("sets");
                for (int j = 0; j < sets.length(); j++) sets.getJSONObject(j);
            }
        }
    }
}
