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
    private static final String DETAILS = "https://world.openfoodfacts.org/api/v2/product/";
    private static final String FIELDS = "code,product_name,product_name_ru,product_name_en,brands,nutriments,nutrition_data_per";
    private static final int MAX_RESPONSE = 512 * 1024;

    record Product(String name, String brand, Double energy, String unit, Nutrients nutrients) {}

    List<Product> search(String term) throws IOException {
        String url = Uri.parse(ENDPOINT).buildUpon()
                .appendQueryParameter("q", term)
                .appendQueryParameter("langs", "ru,en")
                .appendQueryParameter("page_size", "25")
                .appendQueryParameter("fields", FIELDS)
                .build().toString();
        return parse(get(url, false));
    }

    List<Product> byBarcode(String code) throws IOException {
        if (!validBarcode(code)) throw new SearchFailure("Введи 8, 12, 13 или 14 цифр штрихкода.");
        String url = Uri.parse(DETAILS + code).buildUpon().appendQueryParameter("fields", FIELDS).build().toString();
        String payload = get(url, true);
        if (payload.isEmpty()) return List.of();
        try {
            JSONObject item = new JSONObject(payload).optJSONObject("product");
            Product product = item == null ? null : product(item);
            return product == null ? List.of() : List.of(product);
        } catch (JSONException error) {
            throw new IOException("Invalid barcode response", error);
        }
    }

    static boolean validBarcode(String value) { return value.matches("[0-9]{8}|[0-9]{12,14}"); }

    private String get(String url, boolean missingAllowed) throws IOException {
        HttpURLConnection request = (HttpURLConnection) new URL(url).openConnection();
        request.setConnectTimeout(10_000);
        request.setReadTimeout(15_000);
        request.setInstanceFollowRedirects(false);
        request.setRequestProperty("Accept", "application/json");
        request.setRequestProperty("User-Agent", "GymApp/1.3.0 (Android; https://github.com/Air4Life/GymApp)");
        try {
            int status = request.getResponseCode();
            if (status == 429) throw new SearchFailure("Сервис ограничил частоту поиска. Попробуй через минуту.");
            if (missingAllowed && status == 404) return "";
            if (status != 200) throw new IOException("Search returned HTTP " + status);
            try (InputStream input = request.getInputStream()) {
                ByteArrayOutputStream response = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                for (int count; (count = input.read(buffer)) != -1;) {
                    if (response.size() + count > MAX_RESPONSE) throw new IOException("Search response too large");
                    response.write(buffer, 0, count);
                }
                return new String(response.toByteArray(), StandardCharsets.UTF_8);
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
                Product product = product(hit);
                if (product == null || product.energy() == null) continue;
                String code = hit.optString("code");
                if (code.isEmpty() || seen.add(code)) result.add(product);
            }
        } catch (JSONException error) {
            throw new IOException("Invalid food search response", error);
        }
        return result;
    }

    private static Product product(JSONObject item) {
        String name = item.optString("product_name_ru").trim();
        if (name.isEmpty()) name = item.optString("product_name").trim();
        if (name.isEmpty()) name = item.optString("product_name_en").trim();
        if (name.isEmpty()) return null;
        if (name.length() > 160) name = name.substring(0, 160);
        org.json.JSONArray brands = item.optJSONArray("brands");
        String brand = brands == null ? item.optString("brands") : brands.optString(0);
        if (brand.startsWith("xx:")) brand = brand.substring(3);
        String unit = item.optString("nutrition_data_per").equalsIgnoreCase("100ml") ? "мл" : "г";

        JSONObject data = item.optJSONObject("nutriments");
        Double energy = data == null ? null : Nutrients.read(data, "energy-kcal_100g");
        if (energy != null && energy > 1000) energy = null;
        Nutrients nutrients = data == null ? Nutrients.EMPTY : new Nutrients(
                macro(data, "proteins_100g"), macro(data, "fat_100g"), macro(data, "carbohydrates_100g"));
        return new Product(name, brand, energy, unit, nutrients);
    }

    private static Double macro(JSONObject data, String key) {
        Double value = Nutrients.read(data, key);
        return value != null && value <= 100 ? value : null;
    }

    static final class SearchFailure extends IOException {
        SearchFailure(String message) { super(message); }
    }
}
