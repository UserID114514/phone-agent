package com.phoneagent.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Fetches available models dynamically from the configured API BASE_URL (/models endpoint). */
public class ModelsFetcher {
    public static String normalizeBase(String raw) {
        if (raw == null) return "";
        String b = raw.trim();
        while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
        if (b.endsWith("/v1")) b = b.substring(0, b.length() - 3);
        while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
        return b;
    }

    public static List<String> fetchModels(String baseUrl, String apiKey) throws Exception {
        String base = normalizeBase(baseUrl);
        if (base.isEmpty()) throw new Exception("请先填写 BASE_URL");
        String endpoint = base + "/v1/models";

        HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
        conn.setConnectTimeout(12000);
        conn.setReadTimeout(15000);
        conn.setRequestMethod("GET");
        if (apiKey != null && !apiKey.isEmpty()) {
            conn.setRequestProperty("Authorization", "Bearer " + apiKey);
            conn.setRequestProperty("x-api-key", apiKey);
        }
        conn.setRequestProperty("anthropic-version", "2023-06-01");

        int code = conn.getResponseCode();
        InputStream in = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
        String body = readText(in);
        conn.disconnect();

        if (code < 200 || code >= 300) {
            String shortMsg = body.length() > 120 ? body.substring(0, 120) + "…" : body;
            throw new Exception("拉取失败 HTTP " + code + ": " + shortMsg);
        }

        JSONObject root = new JSONObject(body);
        JSONArray arr = root.optJSONArray("data");
        if (arr == null) arr = root.optJSONArray("models");
        if (arr == null) throw new Exception("返回中未找到模型列表 data 数组");

        List<String> models = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            Object item = arr.get(i);
            String id = null;
            if (item instanceof JSONObject) {
                JSONObject o = (JSONObject) item;
                id = o.optString("id", null);
                if (id == null || id.isEmpty()) id = o.optString("name", null);
            } else if (item instanceof String) {
                id = (String) item;
            }
            if (id != null && !id.isEmpty() && !models.contains(id)) models.add(id);
        }
        if (models.isEmpty()) throw new Exception("模型列表为空");
        return models;
    }

    private static String readText(InputStream in) throws Exception {
        if (in == null) return "";
        BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = r.readLine()) != null) sb.append(line);
        return sb.toString();
    }
}
