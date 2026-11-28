package com.air4life.gymapp;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.Set;

final class AnalysisReport {
    static JSONObject parse(String response, String period, JSONObject sources) throws IOException {
        try {
            JSONObject received = new JSONObject(response);
            String coverage = received.getString("coverage").trim();
            JSONArray findings = new JSONArray();
            for (JSONObject row : LocalStore.rows(received.getJSONArray("findings"))) {
                String text = row.optString("text").trim();
                if (text.isEmpty()) continue;
                JSONArray dates = row.optJSONArray("dates");
                if (dates == null) continue;
                Set<String> valid = new LinkedHashSet<>();
                for (int i = 0; i < dates.length(); i++) {
                    String date = dates.optString(i);
                    if (sources.optJSONArray(date) != null) valid.add(date);
                }
                if (!valid.isEmpty()) findings.put(LocalStore.json("text", text, "dates", new JSONArray(valid)));
                if (findings.length() == 3) break;
            }
            if (findings.length() == 0 && coverage.isEmpty()) {
                throw new IOException("В ответе нет наблюдений со ссылками на записи.");
            }
            return LocalStore.json("period", period, "findings", findings, "coverage", coverage, "sources", sources);
        } catch (JSONException invalid) {
            throw new IOException("Не удалось прочитать структурированный ответ ChatGPT.", invalid);
        }
    }

    static String displayDate(String date) {
        try { return MainActivity.dateYear(LocalDate.parse(date)); }
        catch (java.time.format.DateTimeParseException invalid) { return date; }
    }
}
