package com.fest.booking;

import com.fest.booking.FestDataStore.BookingRecord;
import com.fest.booking.FestDataStore.FestEvent;
import com.fest.events.EventTrack;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lightweight Supabase PostgREST client using JDK 17's built-in HttpClient.
 */
public class SupabaseClient {

    private final String baseUrl;
    private final String apiKey;
    private final HttpClient http;

    public SupabaseClient(String baseUrl, String apiKey) {
        this.baseUrl = normalizeBaseUrl(baseUrl);
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    public static SupabaseClient fromEnvironment(Path envFile) {
        Map<String, String> dotEnv = loadDotEnv(envFile);
        String url = firstNonEmpty(System.getenv("SUPABASE_URL"), dotEnv.get("SUPABASE_URL"));
        String key = firstNonEmpty(System.getenv("SUPABASE_KEY"), dotEnv.get("SUPABASE_KEY"));
        if (url.isEmpty() || key.isEmpty()
                || url.contains("your-project-ref")
                || key.contains("your-supabase")
                || key.contains("paste-your-supabase")) {
            return null;
        }
        return new SupabaseClient(url, key);
    }

    public Map<String, String> fetchOrganizers() throws IOException, InterruptedException {
        String body = send("GET", "/rest/v1/fest_organizers?select=username,password_hash", null);
        List<?> arr = asList(parseJson(body));
        Map<String, String> map = new LinkedHashMap<>();
        for (Object item : arr) {
            Map<?, ?> m = asMap(item);
            String u = str(m, "username").toLowerCase();
            String h = str(m, "password_hash");
            if (!u.isEmpty() && !h.isEmpty()) {
                map.put(u, h);
            }
        }
        return map;
    }

    public void insertOrganizer(String username, String passwordHash) throws IOException, InterruptedException {
        String json = "{\"username\":" + q(username) + ",\"password_hash\":" + q(passwordHash) + "}";
        send("POST", "/rest/v1/fest_organizers", json);
    }

    public List<FestEvent> fetchEvents() throws IOException, InterruptedException {
        String body = send("GET", "/rest/v1/fest_events?select=*&order=created_at.asc,id.asc", null);
        List<?> arr = asList(parseJson(body));
        List<FestEvent> list = new ArrayList<>();
        for (Object item : arr) {
            Map<?, ?> m = asMap(item);
            String creator = str(m, "created_by");
            list.add(new FestEvent(
                    str(m, "id"),
                    str(m, "title"),
                    EventTrack.valueOf(str(m, "track")),
                    str(m, "criteria"),
                    str(m, "schedule"),
                    num(m, "college_fee"),
                    num(m, "external_fee"),
                    num(m, "max_team_size"),
                    creator.isEmpty() ? "organizer" : creator
            ));
        }
        return list;
    }

    public void insertEvent(FestEvent ev) throws IOException, InterruptedException {
        String json = "{"
                + "\"id\":" + q(ev.id)
                + ",\"title\":" + q(ev.title)
                + ",\"track\":" + q(ev.track.name())
                + ",\"criteria\":" + q(ev.criteria)
                + ",\"schedule\":" + q(ev.schedule)
                + ",\"college_fee\":" + ev.collegeFee
                + ",\"external_fee\":" + ev.externalFee
                + ",\"max_team_size\":" + ev.maxTeamSize
                + ",\"created_by\":" + q(ev.createdBy)
                + "}";
        send("POST", "/rest/v1/fest_events", json);
    }

    public void deleteEvent(String eventId) throws IOException, InterruptedException {
        send("DELETE", "/rest/v1/fest_events?id=eq." + encode(eventId), null);
    }

    public List<BookingRecord> fetchBookings() throws IOException, InterruptedException {
        String body = send("GET", "/rest/v1/fest_bookings?select=*&order=created_at.asc,ticket_id.asc", null);
        List<?> arr = asList(parseJson(body));
        List<BookingRecord> list = new ArrayList<>();
        for (Object item : arr) {
            Map<?, ?> m = asMap(item);
            list.add(new BookingRecord(
                    str(m, "ticket_id"),
                    str(m, "transaction_id"),
                    str(m, "usn"),
                    str(m, "name"),
                    str(m, "college_name"),
                    str(m, "event_id"),
                    str(m, "event_title"),
                    EventTrack.valueOf(str(m, "track")),
                    str(m, "participant_type"),
                    num(m, "amount_paid"),
                    str(m, "payment_method"),
                    str(m, "payment_ref"),
                    num(m, "seat_row"),
                    num(m, "seat_num"),
                    bool(m, "checked_in"),
                    str(m, "registered_at")
            ));
        }
        return list;
    }

    public void insertBookings(List<BookingRecord> records) throws IOException, InterruptedException {
        if (records == null || records.isEmpty()) return;
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < records.size(); i++) {
            if (i > 0) sb.append(",");
            BookingRecord r = records.get(i);
            sb.append("{")
              .append("\"ticket_id\":").append(q(r.ticketId))
              .append(",\"transaction_id\":").append(q(r.transactionId))
              .append(",\"usn\":").append(q(r.usn))
              .append(",\"name\":").append(q(r.name))
              .append(",\"college_name\":").append(q(r.collegeName))
              .append(",\"event_id\":").append(q(r.eventId))
              .append(",\"event_title\":").append(q(r.eventTitle))
              .append(",\"track\":").append(q(r.track.name()))
              .append(",\"participant_type\":").append(q(r.participantType))
              .append(",\"amount_paid\":").append(r.amountPaid)
              .append(",\"payment_method\":").append(q(r.paymentMethod))
              .append(",\"payment_ref\":").append(q(r.paymentRef))
              .append(",\"seat_row\":").append(r.row)
              .append(",\"seat_num\":").append(r.seat)
              .append(",\"checked_in\":").append(r.checkedIn)
              .append(",\"registered_at\":").append(q(r.registeredAt))
              .append("}");
        }
        sb.append("]");
        send("POST", "/rest/v1/fest_bookings", sb.toString());
    }

    public void updateCheckIn(String ticketId, boolean checkedIn) throws IOException, InterruptedException {
        String json = "{\"checked_in\":" + checkedIn + "}";
        send("PATCH", "/rest/v1/fest_bookings?ticket_id=eq." + encode(ticketId), json);
    }

    public void deleteBooking(String ticketId) throws IOException, InterruptedException {
        send("DELETE", "/rest/v1/fest_bookings?ticket_id=eq." + encode(ticketId), null);
    }

    public void deleteBookingsByEvent(String eventId) throws IOException, InterruptedException {
        send("DELETE", "/rest/v1/fest_bookings?event_id=eq." + encode(eventId), null);
    }

    private String send(String method, String pathAndQuery, String jsonBody) throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + pathAndQuery))
                .timeout(Duration.ofSeconds(15))
                .header("apikey", apiKey)
                .header("Authorization", "Bearer " + apiKey)
                .header("Accept", "application/json");

        if (jsonBody != null) {
            builder.header("Content-Type", "application/json")
                   .header("Prefer", "return=minimal")
                   .method(method, HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }

        HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("Supabase HTTP " + response.statusCode() + ": " + response.body());
        }
        return response.body();
    }

    public static Map<String, String> loadDotEnv(Path envFile) {
        Map<String, String> map = new HashMap<>();
        if (envFile == null || !Files.exists(envFile)) {
            return map;
        }
        try {
            for (String rawLine : Files.readAllLines(envFile, StandardCharsets.UTF_8)) {
                String line = rawLine.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                String k = line.substring(0, eq).trim();
                String v = line.substring(eq + 1).trim();
                if ((v.startsWith("\"") && v.endsWith("\"")) || (v.startsWith("'") && v.endsWith("'"))) {
                    v = v.substring(1, v.length() - 1);
                }
                map.put(k, v);
            }
        } catch (IOException ignored) {
        }
        return map;
    }

    public static String firstNonEmpty(String a, String b) {
        if (a != null && !a.trim().isEmpty()) return a.trim();
        if (b != null && !b.trim().isEmpty()) return b.trim();
        return "";
    }

    private static String normalizeBaseUrl(String s) {
        if (s == null) return "";
        String t = s.trim();
        while (t.endsWith("/")) {
            t = t.substring(0, t.length() - 1);
        }
        if (t.endsWith("/rest/v1")) {
            t = t.substring(0, t.length() - "/rest/v1".length());
        }
        return t;
    }

    private static String encode(String val) {
        return URLEncoder.encode(val, StandardCharsets.UTF_8);
    }

    private static String q(String val) {
        if (val == null) return "null";
        return "\"" + val.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r") + "\"";
    }

    private static String str(Map<?, ?> m, String key) {
        Object v = m.get(key);
        return v == null ? "" : String.valueOf(v);
    }

    private static int num(Map<?, ?> m, String key) {
        Object v = m.get(key);
        if (v instanceof Number) return ((Number) v).intValue();
        return v == null ? 0 : Integer.parseInt(String.valueOf(v));
    }

    private static boolean bool(Map<?, ?> m, String key) {
        Object v = m.get(key);
        if (v instanceof Boolean) return (Boolean) v;
        return Boolean.parseBoolean(String.valueOf(v));
    }

    private static List<?> asList(Object obj) {
        return obj instanceof List<?> ? (List<?>) obj : List.of();
    }

    private static Map<?, ?> asMap(Object obj) {
        return obj instanceof Map<?, ?> ? (Map<?, ?>) obj : Map.of();
    }

    // Minimal recursive-descent JSON parser for PostgREST responses
    static Object parseJson(String json) {
        if (json == null || json.trim().isEmpty()) {
            return List.of();
        }
        return new JsonParser(json).parseValue();
    }

    private static final class JsonParser {
        private final String s;
        private int pos = 0;

        JsonParser(String s) {
            this.s = s;
        }

        Object parseValue() {
            skipWhitespace();
            if (pos >= s.length()) throw new IllegalArgumentException("Unexpected end of JSON");
            char c = s.charAt(pos);
            if (c == '{') return parseObject();
            if (c == '[') return parseArray();
            if (c == '"') return parseString();
            if (c == 't' || c == 'f') return parseBoolean();
            if (c == 'n') return parseNull();
            return parseNumber();
        }

        Map<String, Object> parseObject() {
            Map<String, Object> map = new LinkedHashMap<>();
            pos++; // '{'
            skipWhitespace();
            if (pos < s.length() && s.charAt(pos) == '}') {
                pos++;
                return map;
            }
            while (pos < s.length()) {
                skipWhitespace();
                String key = parseString();
                skipWhitespace();
                if (pos >= s.length() || s.charAt(pos) != ':') {
                    throw new IllegalArgumentException("Expected ':' in JSON object");
                }
                pos++;
                Object val = parseValue();
                map.put(key, val);
                skipWhitespace();
                if (pos < s.length() && s.charAt(pos) == ',') {
                    pos++;
                } else if (pos < s.length() && s.charAt(pos) == '}') {
                    pos++;
                    return map;
                } else {
                    throw new IllegalArgumentException("Malformed JSON object");
                }
            }
            return map;
        }

        List<Object> parseArray() {
            List<Object> list = new ArrayList<>();
            pos++; // '['
            skipWhitespace();
            if (pos < s.length() && s.charAt(pos) == ']') {
                pos++;
                return list;
            }
            while (pos < s.length()) {
                list.add(parseValue());
                skipWhitespace();
                if (pos < s.length() && s.charAt(pos) == ',') {
                    pos++;
                } else if (pos < s.length() && s.charAt(pos) == ']') {
                    pos++;
                    return list;
                } else {
                    throw new IllegalArgumentException("Malformed JSON array");
                }
            }
            return list;
        }

        String parseString() {
            pos++; // '"'
            StringBuilder sb = new StringBuilder();
            while (pos < s.length()) {
                char c = s.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c == '\\' && pos < s.length()) {
                    char esc = s.charAt(pos++);
                    switch (esc) {
                        case '"': sb.append('"'); break;
                        case '\\': sb.append('\\'); break;
                        case '/': sb.append('/'); break;
                        case 'b': sb.append('\b'); break;
                        case 'f': sb.append('\f'); break;
                        case 'n': sb.append('\n'); break;
                        case 'r': sb.append('\r'); break;
                        case 't': sb.append('\t'); break;
                        case 'u':
                            if (pos + 4 <= s.length()) {
                                sb.append((char) Integer.parseInt(s.substring(pos, pos + 4), 16));
                                pos += 4;
                            }
                            break;
                        default: sb.append(esc);
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new IllegalArgumentException("Unterminated JSON string");
        }

        Object parseBoolean() {
            if (s.startsWith("true", pos)) {
                pos += 4;
                return Boolean.TRUE;
            }
            if (s.startsWith("false", pos)) {
                pos += 5;
                return Boolean.FALSE;
            }
            throw new IllegalArgumentException("Invalid boolean in JSON");
        }

        Object parseNull() {
            if (s.startsWith("null", pos)) {
                pos += 4;
                return null;
            }
            throw new IllegalArgumentException("Invalid null in JSON");
        }

        Number parseNumber() {
            int start = pos;
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if ((c >= '0' && c <= '9') || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') {
                    pos++;
                } else {
                    break;
                }
            }
            String numStr = s.substring(start, pos);
            if (numStr.contains(".") || numStr.contains("e") || numStr.contains("E")) {
                return Double.parseDouble(numStr);
            }
            return Long.parseLong(numStr);
        }

        void skipWhitespace() {
            while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) {
                pos++;
            }
        }
    }
}
