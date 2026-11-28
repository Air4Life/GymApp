package com.air4life.gymapp;

import android.net.Uri;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class FoodSearchClient {
    static final String NAME = "Open Food Facts";
    static final String LICENSE = "https://world.openfoodfacts.org/data";
    private static final String ENDPOINT = "https://search.openfoodfacts.org/search";
    private static final int MAX_RESPONSE = 512 * 1024;

    record Product(String name, String brand, double energy, String unit) {}

    List<Product> search(String term) throws IOException {
        String url = Uri.parse(ENDPOINT).buildUpon()
                .appendQueryParameter("q", term)
                .appendQueryParameter("langs", "ru,en")
                .appendQueryParameter("page_size", "25")
                .appendQueryParameter("fields", "code,product_name,product_name_ru,product_name_en,brands,nutriments,nutrition_data_per")
                .build().toString();
        HttpURLConnection request = (HttpURLConnection) new URL(url).openConnection();
        request.setConnectTimeout(10_000);
        request.setReadTimeout(15_000);
        request.setInstanceFollowRedirects(false);
        request.setRequestProperty("Accept", "application/json");
        request.setRequestProperty("User-Agent", "GymApp/1.2.0 (Android; https://github.com/Air4Life/GymApp)");
        try {
            int status = request.getResponseCode();
            if (status == 429) throw new SearchFailure("Сервис ограничил частоту поиска. Попробуй через минуту.");
            if (status != 200) throw new IOException("Search returned HTTP " + status);
            try (InputStream input = request.getInputStream()) {
                ByteArrayOutputStream response = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                for (int count; (count = input.read(buffer)) != -1;) {
                    if (response.size() + count > MAX_RESPONSE) throw new IOException("Search response too large");
                    response.write(buffer, 0, count);
                }
                return parse(new String(response.toByteArray(), StandardCharsets.UTF_8));
            }
        } finally {
            request.disconnect();
        }
    }

    static List<Product> parse(String body) throws IOException {
        List<Product> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        try {
            JSONObject response = new JSONObject(body);
            for (JSONObject hit : LocalStore.rows(response.getJSONArray("hits"))) {
                JSONObject nutrition = hit.optJSONObject("nutriments");
                double energy = nutrition == null ? Double.NaN : nutrition.optDouble("energy-kcal_100g");
                if (!Double.isFinite(energy) || energy < 0 || energy > 1000) continue;
                String code = hit.optString("code");
                if (!code.isEmpty() && !seen.add(code)) continue;
                String name = hit.optString("product_name_ru").trim();
                if (name.isEmpty()) name = hit.optString("product_name").trim();
                if (name.isEmpty()) name = hit.optString("product_name_en").trim();
                if (name.isEmpty()) continue;
                if (name.length() > 160) name = name.substring(0, 160);
                org.json.JSONArray brands = hit.optJSONArray("brands");
                String brand = brands == null ? hit.optString("brands") : brands.optString(0);
                if (brand.startsWith("xx:")) brand = brand.substring(3);
                String unit = hit.optString("nutrition_data_per").equalsIgnoreCase("100ml") ? "мл" : "г";
                result.add(new Product(name, brand, energy, unit));
            }
        } catch (JSONException error) {
            throw new IOException("Invalid food search response", error);
        }
        return result;
    }

    static final class SearchFailure extends IOException {
        SearchFailure(String message) { super(message); }
    }
}
