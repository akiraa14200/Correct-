package app.ninetail.browser;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Online music search adapter based on the InnerTube WEB_REMIX request
 * conventions used by Velune. This class only searches catalogue metadata:
 * it does not download, cache, or export audio.
 *
 * Velune is maintained by Nikhil Vishwakarma and is licensed under GPL-3.0.
 */
final class VeluneMusicSearch {
    private static final String ENDPOINT =
        "https://music.youtube.com/youtubei/v1/search?prettyPrint=false";
    private static final String CLIENT_VERSION = "1.20260114.01.00";
    private static final String USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36";

    static final class Item {
        final String id;
        final String title;
        final String subtitle;
        final String thumbnail;
        final String kind;

        Item(String id, String title, String subtitle, String thumbnail, String kind) {
            this.id = id;
            this.title = title;
            this.subtitle = subtitle;
            this.thumbnail = thumbnail;
            this.kind = kind;
        }

        String openUrl() {
            if ("SONG".equals(kind)) return "https://music.youtube.com/watch?v=" + id;
            if ("ARTIST".equals(kind)) return "https://music.youtube.com/channel/" + id;
            if ("ALBUM".equals(kind)) return "https://music.youtube.com/browse/" + id;
            return "https://music.youtube.com/playlist?list=" + id;
        }
    }

    private VeluneMusicSearch() {}

    static List<Item> search(String query) throws Exception {
        String clean = query == null ? "" : query.trim();
        if (clean.isEmpty()) return new ArrayList<>();

        HttpURLConnection connection = (HttpURLConnection) new URL(ENDPOINT).openConnection();
        try {
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(12000);
            connection.setReadTimeout(15000);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setRequestProperty("X-Goog-Api-Format-Version", "1");
            connection.setRequestProperty("X-YouTube-Client-Name", "67");
            connection.setRequestProperty("X-YouTube-Client-Version", CLIENT_VERSION);
            connection.setRequestProperty("X-Origin", "https://music.youtube.com");
            connection.setRequestProperty("Referer", "https://music.youtube.com/");
            connection.setRequestProperty("User-Agent", USER_AGENT);

            JSONObject client = new JSONObject();
            client.put("clientName", "WEB_REMIX");
            client.put("clientVersion", CLIENT_VERSION);
            client.put("hl", "en");
            client.put("gl", "IN");
            JSONObject context = new JSONObject();
            context.put("client", client);
            JSONObject body = new JSONObject();
            body.put("context", context);
            body.put("query", clean);

            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(payload);
            }

            int status = connection.getResponseCode();
            InputStream stream = status >= 200 && status < 300
                ? connection.getInputStream() : connection.getErrorStream();
            String response = readAll(stream);
            if (status < 200 || status >= 300) {
                throw new IllegalStateException("Music search returned HTTP " + status);
            }
            JSONObject root = new JSONObject(response);
            JSONObject responseContext = root.optJSONObject("responseContext");
            if (responseContext != null) {
                String receivedVisitorData = responseContext.optString("visitorData", "");
                if (!receivedVisitorData.isEmpty() && !"null".equals(receivedVisitorData)) {
                    app.ninetail.browser.music.MusicVisitorData.setValue(receivedVisitorData);
                }
            }
            return parse(root);
        } finally {
            connection.disconnect();
        }
    }

    private static String readAll(InputStream input) throws Exception {
        if (input == null) return "";
        try (InputStream in = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    private static List<Item> parse(JSONObject root) {
        List<Item> items = new ArrayList<>();
        collectRenderers(root, items);
        return items;
    }

    /*
     * Velune's search summary contains several renderer families (music shelves,
     * card shelves and nested sections). Walk the response tree rather than
     * assuming every result is under one tab/shelf shape.
     */
    private static void collectRenderers(Object node, List<Item> items) {
        if (node instanceof JSONObject) {
            JSONObject object = (JSONObject) node;
            JSONObject renderer = object.optJSONObject("musicResponsiveListItemRenderer");
            if (renderer != null) {
                Item item = parseItem(renderer);
                if (item != null && !contains(items, item.id)) items.add(item);
            }
            if (items.size() >= 40) return;
            java.util.Iterator<String> keys = object.keys();
            while (keys.hasNext() && items.size() < 40) {
                String key = keys.next();
                Object child = object.opt(key);
                if (child instanceof JSONObject || child instanceof JSONArray) {
                    collectRenderers(child, items);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length() && items.size() < 40; i++) {
                collectRenderers(array.opt(i), items);
            }
        }
    }

    private static Item parseItem(JSONObject renderer) {
        JSONArray columns = renderer.optJSONArray("flexColumns");
        if (columns == null || columns.length() == 0) return null;
        String title = columnText(objectAt(columns, 0));
        if (title.isEmpty()) return null;
        String subtitle = columns.length() > 1 ? columnText(objectAt(columns, 1)) : "";

        JSONObject endpoint = renderer.optJSONObject("navigationEndpoint");
        JSONObject browse = endpoint == null ? null : endpoint.optJSONObject("browseEndpoint");
        String browseId = browse == null ? "" : browse.optString("browseId", "");
        JSONObject playlistData = renderer.optJSONObject("playlistItemData");
        String videoId = playlistData == null ? "" : playlistData.optString("videoId", "");

        // Match Velune's MusicResponsiveListItemRenderer.isSong contract:
        // do not recursively pick an arbitrary nested videoId (which can turn
        // unrelated video/artist/playlist renderers into false song results).
        boolean songEndpoint = endpoint == null
            || endpoint.optJSONObject("watchEndpoint") != null
            || endpoint.optJSONObject("watchPlaylistEndpoint") != null;

        String kind;
        String id;
        if (!videoId.isEmpty() && songEndpoint) {
            kind = "SONG";
            id = videoId;
        } else if (browseId.startsWith("UC")) {
            kind = "ARTIST";
            id = browseId;
        } else if (browseId.startsWith("MPRE") || browseId.startsWith("MPLA")) {
            kind = "ALBUM";
            id = browseId;
        } else if (browseId.startsWith("VL")) {
            kind = "PLAYLIST";
            id = browseId.substring(2);
        } else {
            return null;
        }

        String thumbnail = findLargestThumbnail(renderer);
        return new Item(id, title, subtitle, thumbnail, kind);
    }

    private static String findString(Object node, String wantedKey) {
        if (node instanceof JSONObject) {
            JSONObject object = (JSONObject) node;
            String value = object.optString(wantedKey, "");
            if (!value.isEmpty() && !"null".equals(value)) return value;
            java.util.Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                Object child = object.opt(keys.next());
                String found = findString(child, wantedKey);
                if (!found.isEmpty()) return found;
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                String found = findString(array.opt(i), wantedKey);
                if (!found.isEmpty()) return found;
            }
        }
        return "";
    }

    private static String findLargestThumbnail(JSONObject renderer) {
        String best = "";
        JSONArray thumbnails = findThumbnails(renderer);
        if (thumbnails != null) {
            int bestWidth = -1;
            for (int i = 0; i < thumbnails.length(); i++) {
                JSONObject thumb = thumbnails.optJSONObject(i);
                if (thumb == null) continue;
                String url = thumb.optString("url", "");
                int width = thumb.optInt("width", 0);
                if (!url.isEmpty() && width >= bestWidth) {
                    best = url;
                    bestWidth = width;
                }
            }
        }
        return best;
    }

    private static JSONArray findThumbnails(Object node) {
        if (node instanceof JSONObject) {
            JSONObject object = (JSONObject) node;
            JSONObject thumbnail = object.optJSONObject("thumbnail");
            if (thumbnail != null) {
                JSONObject music = thumbnail.optJSONObject("musicThumbnailRenderer");
                JSONObject nested = music == null ? null : music.optJSONObject("thumbnail");
                if (nested != null && nested.optJSONArray("thumbnails") != null) {
                    return nested.optJSONArray("thumbnails");
                }
                if (thumbnail.optJSONArray("thumbnails") != null) return thumbnail.optJSONArray("thumbnails");
            }
            java.util.Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                JSONArray found = findThumbnails(object.opt(keys.next()));
                if (found != null) return found;
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                JSONArray found = findThumbnails(array.opt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static String columnText(JSONObject column) {
        if (column == null) return "";
        JSONObject renderer = column.optJSONObject("musicResponsiveListItemFlexColumnRenderer");
        JSONObject text = renderer == null ? null : renderer.optJSONObject("text");
        if (text == null) return "";
        String simple = text.optString("simpleText", "");
        if (!simple.isEmpty()) return simple;
        JSONArray runs = text.optJSONArray("runs");
        if (runs == null) return "";
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) {
            JSONObject run = objectAt(runs, i);
            if (run != null) {
                String part = run.optString("text", "");
                if (!part.isEmpty()) {
                    if (result.length() > 0) result.append(" ");
                    result.append(part);
                }
            }
        }
        return result.toString().trim();
    }

    private static JSONObject objectAt(JSONArray array, int index) {
        if (array == null || index < 0 || index >= array.length()) return null;
        return array.optJSONObject(index);
    }

    private static boolean contains(List<Item> items, String id) {
        for (Item item : items) if (item.id.equals(id)) return true;
        return false;
    }
}
