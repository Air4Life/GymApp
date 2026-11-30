package com.air4life.gymapp;

import android.content.Context;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

/** The journal and all editable drafts live in the app's private, non-backed-up directory. */
final class LocalStore {
    private final AtomicFile file;
    private JSONObject state;

    LocalStore(Context context) throws IOException {
        file = new AtomicFile(new File(context.getNoBackupFilesDir(), "journal.json"));
        try {
            state = new JSONObject(new String(file.readFully(), java.nio.charset.StandardCharsets.UTF_8));
        } catch (java.io.FileNotFoundException absent) {
            state = new JSONObject();
        } catch (JSONException damaged) {
            throw new IOException("Не удалось прочитать дневник", damaged);
        }
        if (state.optInt("version", 1) != 1) throw new IOException("Версия дневника не поддерживается");
    }

    static JSONObject json(Object... entries) {
        JSONObject result = new JSONObject();
        for (int i = 0; i < entries.length; i += 2) set(result, (String) entries[i], entries[i + 1]);
        return result;
    }

    static void set(JSONObject object, String key, Object value) {
        try {
            object.put(key, value);
        } catch (JSONException e) {
            throw new IllegalArgumentException(key, e);
        }
    }

    static JSONObject copy(JSONObject object) {
        try {
            return new JSONObject(object.toString());
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    static JSONArray array(JSONObject object, String key) {
        JSONArray value = object.optJSONArray(key);
        return value != null ? value : new JSONArray();
    }

    static List<JSONObject> rows(JSONArray array) {
        List<JSONObject> result = new ArrayList<>(array.length());
        for (int i = 0; i < array.length(); i++) {
            JSONObject row = array.optJSONObject(i);
            if (row != null) result.add(row);
        }
        return result;
    }

    static LocalDate monday(LocalDate date) {
        return date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    @FunctionalInterface
    private interface Change {
        void apply(JSONObject root);
    }

    private void update(Change change) throws IOException {
        JSONObject next = copy(state);
        change.apply(next);
        write(next);
    }

    JSONObject snapshot() { return copy(state); }

    void restore(JSONObject journal) throws IOException { write(copy(journal)); }

    private void write(JSONObject next) throws IOException {
        set(next, "version", 1);
        FileOutputStream output = file.startWrite();
        try {
            output.write(next.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            file.finishWrite(output);
        } catch (IOException | RuntimeException error) {
            file.failWrite(output);
            throw error;
        }
        state = next;
    }

    private static JSONObject section(JSONObject root, String key) {
        JSONObject current = root.optJSONObject(key);
        if (current != null) return current;
        JSONObject section = new JSONObject();
        set(root, key, section);
        return section;
    }

    JSONObject plan(LocalDate day) {
        JSONObject value = section(state, "plans").optJSONObject(day.toString());
        return value == null ? null : copy(value);
    }

    void savePlan(LocalDate day, JSONObject plan) throws IOException {
        update(root -> set(section(root, "plans"), day.toString(), copy(plan)));
    }

    void deletePlan(LocalDate day) throws IOException {
        update(root -> section(root, "plans").remove(day.toString()));
    }

    enum MoveResult { MOVED, OCCUPIED, MISSING }

    MoveResult movePlan(LocalDate source, LocalDate destination) throws IOException {
        JSONObject planned = plan(source);
        if (planned == null) return MoveResult.MISSING;
        if (plan(destination) != null) return MoveResult.OCCUPIED;
        update(root -> {
            JSONObject plans = section(root, "plans");
            plans.remove(source.toString());
            set(plans, destination.toString(), planned);
            JSONObject active = root.optJSONObject("active");
            if (active != null && source.toString().equals(active.optString("plannedDate"))) {
                set(active, "plannedDate", destination.toString());
            }
        });
        return MoveResult.MOVED;
    }

    List<JSONObject> plannedWeek(LocalDate start) {
        List<JSONObject> plans = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            JSONObject planned = plan(start.plusDays(i));
            if (planned != null) plans.add(planned);
        }
        return plans;
    }

    JSONObject trainingCycle() {
        JSONObject cycle = state.optJSONObject("trainingCycle");
        return cycle == null ? null : copy(cycle);
    }

    void saveCycle(List<JSONObject> plans) throws IOException {
        update(root -> set(root, "trainingCycle",
                json("id", newId(), "next", 0, "plans", new JSONArray(plans))));
    }

    void clearCycle() throws IOException {
        update(root -> root.remove("trainingCycle"));
    }

    List<JSONObject> templates() {
        JSONObject plans = section(state, "plans");
        List<JSONObject> result = new ArrayList<>();
        java.util.HashSet<String> names = new java.util.HashSet<>();
        List<String> dates = new ArrayList<>();
        plans.keys().forEachRemaining(dates::add);
        dates.sort(Comparator.reverseOrder());
        for (String date : dates) {
            JSONObject plan = plans.optJSONObject(date);
            if (names.add(plan.optString("name"))) result.add(copy(plan));
        }
        return result;
    }

    record CopyResult(int added, int occupied) {}

    CopyResult copyWeek(LocalDate source, LocalDate destination, int weeks) throws IOException {
        if (!source.equals(monday(source)) || !destination.equals(monday(destination))
                || weeks < 1 || weeks > 52) throw new IllegalArgumentException("Неверный период");
        List<JSONObject> original = new ArrayList<>();
        for (int day = 0; day < 7; day++) original.add(plan(source.plusDays(day)));
        int[] counts = new int[2];
        update(root -> {
            JSONObject plans = section(root, "plans");
            for (int week = 0; week < weeks; week++) {
                for (int day = 0; day < 7; day++) {
                    JSONObject value = original.get(day);
                    if (value == null) continue;
                    String target = destination.plusWeeks(week).plusDays(day).toString();
                    if (plans.has(target)) {
                        counts[1]++;
                    } else {
                        set(plans, target, copy(value));
                        counts[0]++;
                    }
                }
            }
        });
        return new CopyResult(counts[0], counts[1]);
    }

    CopyResult applyWeek(LocalDate start, List<JSONObject> days) throws IOException {
        int[] counts = new int[2];
        update(root -> {
            JSONObject plans = section(root, "plans");
            for (JSONObject day : days) {
                String date = start.plusDays(day.optInt("day") - 1).toString();
                if (plans.has(date)) counts[1]++;
                else {
                    set(plans, date, copy(day));
                    counts[0]++;
                }
            }
        });
        return new CopyResult(counts[0], counts[1]);
    }

    JSONObject draft(boolean live) {
        JSONObject draft = state.optJSONObject(live ? "active" : "retro");
        return draft == null ? null : copy(draft);
    }

    void saveDraft(boolean live, JSONObject draft) throws IOException {
        update(root -> set(root, live ? "active" : "retro", draft == null ? null : copy(draft)));
    }

    void finish(JSONObject workout, boolean live, boolean editing) throws IOException {
        update(root -> {
            set(section(root, "workouts"), workout.optString("id"), copy(workout));
            if (!editing) root.remove(live ? "active" : "retro");
            if (!editing && live) {
                JSONObject cycle = root.optJSONObject("trainingCycle");
                if (cycle != null && cycle.optString("id").equals(workout.optString("cycleId"))
                        && cycle.optInt("next") == workout.optInt("cyclePosition", -1)) {
                    set(cycle, "next", cycle.optInt("next") + 1);
                }
            }
            section(root, "analysis").remove("workout:" + workout.optString("id"));
            section(root, "analysis").remove("combined");
        });
    }

    void deleteWorkout(String id) throws IOException {
        update(root -> {
            section(root, "workouts").remove(id);
            section(root, "analysis").remove("workout:" + id);
            section(root, "analysis").remove("combined");
        });
    }

    JSONObject workout(String id) {
        JSONObject value = section(state, "workouts").optJSONObject(id);
        return value == null ? null : copy(value);
    }

    List<JSONObject> workouts() { return ordered("workouts"); }

    List<JSONObject> measurements() { return ordered("measurements"); }

    List<JSONObject> personalExercises() { return ordered("personalExercises"); }

    void savePersonalExercise(JSONObject exercise) throws IOException {
        update(root -> set(section(root, "personalExercises"), exercise.optString("id"), copy(exercise)));
    }

    List<NutritionEntry> nutrition() {
        List<NutritionEntry> records = new ArrayList<>();
        for (JSONObject row : ordered("nutrition")) records.add(NutritionEntry.fromJson(row));
        records.sort(NutritionEntry.RECENT_FIRST);
        return records;
    }

    void saveNutrition(NutritionEntry entry) throws IOException {
        saveNutrition(List.of(entry));
    }

    void saveNutrition(List<NutritionEntry> entries) throws IOException {
        update(root -> {
            JSONObject index = section(root, "nutrition");
            for (NutritionEntry entry : entries) set(index, entry.id(), entry.toJson());
            section(root, "analysis").remove("combined");
        });
    }

    List<JSONObject> mealTemplates() { return ordered("mealTemplates"); }

    void saveMealTemplate(JSONObject template) throws IOException {
        update(root -> set(section(root, "mealTemplates"), template.optString("id"), copy(template)));
    }

    void deleteMealTemplate(String id) throws IOException {
        update(root -> section(root, "mealTemplates").remove(id));
    }

    List<MachineProfile> machines() {
        List<MachineProfile> machines = new ArrayList<>();
        for (JSONObject row : ordered("machines")) machines.add(MachineProfile.fromJson(row));
        machines.sort(Comparator.comparing(MachineProfile::name,
                java.text.Collator.getInstance(java.util.Locale.forLanguageTag("ru"))));
        return machines;
    }

    MachineProfile machine(String id) {
        JSONObject row = section(state, "machines").optJSONObject(id);
        return row == null ? null : MachineProfile.fromJson(row);
    }

    MachineProfile machineFor(String exerciseId) {
        return machine(section(state, "exerciseMachines").optString(exerciseId));
    }

    List<String> linkedExercises(String machineId) {
        List<String> result = new ArrayList<>();
        JSONObject links = section(state, "exerciseMachines");
        for (Iterator<String> keys = links.keys(); keys.hasNext();) {
            String exercise = keys.next();
            if (machineId.equals(links.optString(exercise))) result.add(exercise);
        }
        return result;
    }

    void saveMachine(MachineProfile machine) throws IOException {
        update(root -> set(section(root, "machines"), machine.id(), machine.toJson()));
    }

    void linkMachine(String exercise, String machineId) throws IOException {
        if (machineId != null && machine(machineId) == null) throw new IOException("Machine no longer exists");
        update(root -> set(section(root, "exerciseMachines"), exercise, machineId));
    }

    void deleteMachine(String machineId) throws IOException {
        List<String> links = linkedExercises(machineId);
        update(root -> {
            section(root, "machines").remove(machineId);
            JSONObject index = section(root, "exerciseMachines");
            for (String exercise : links) index.remove(exercise);
        });
    }

    void deleteNutrition(String id) throws IOException {
        update(root -> {
            section(root, "nutrition").remove(id);
            section(root, "analysis").remove("combined");
        });
    }

    private List<JSONObject> ordered(String section) {
        JSONObject index = section(state, section);
        List<JSONObject> result = new ArrayList<>();
        for (Iterator<String> keys = index.keys(); keys.hasNext();) {
            result.add(copy(index.optJSONObject(keys.next())));
        }
        result.sort(Comparator.comparing((JSONObject row) -> row.optString("date"))
                .thenComparingLong(row -> row.optLong("savedAt")).reversed());
        return result;
    }

    void saveMeasurement(JSONObject value) throws IOException {
        update(root -> {
            String id = value.optString("id");
            set(section(root, "measurements"), id, copy(value));
            section(root, "analysis").remove("body");
        });
    }

    void deleteMeasurement(String id) throws IOException {
        update(root -> {
            section(root, "measurements").remove(id);
            section(root, "analysis").remove("body");
        });
    }

    JSONObject energyProfile() {
        JSONObject profile = state.optJSONObject("energyProfile");
        return profile == null ? null : copy(profile);
    }

    void saveEnergyProfile(JSONObject profile) throws IOException {
        update(root -> set(root, "energyProfile", copy(profile)));
    }

    void saveCombinedAnalysis(JSONObject value) throws IOException {
        update(root -> set(section(root, "analysis"), "combined", copy(value)));
    }

    String archivedCatalog() { return state.optString("archivedCatalog"); }

    JSONObject analysis(String key) { return section(state, "analysis").optJSONObject(key); }

    void saveAnalysis(String key, String result, String period) throws IOException {
        update(root -> set(section(root, "analysis"), key, json("result", result, "period", period)));
    }

    JSONObject previous(String exerciseId, LocalDate before, String excluding) {
        for (JSONObject workout : workouts()) {
            if (workout.optString("id").equals(excluding)) continue;
            if (LocalDate.parse(workout.optString("date")).isAfter(before)) continue;
            for (JSONObject movement : rows(array(workout, "exercises"))) {
                if (!exerciseId.equals(movement.optString("id"))) continue;
                JSONArray sets = array(movement, "sets");
                if (sets.length() > 0) return sets.optJSONObject(sets.length() - 1);
            }
        }
        return null;
    }

    static String newId() { return UUID.randomUUID().toString(); }
}
