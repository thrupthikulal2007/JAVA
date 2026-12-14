package com.fest.booking;

import com.fest.booking.FestDataStore.BookingRecord;
import com.fest.booking.FestDataStore.FestEvent;
import com.fest.events.EventTrack;
import com.fest.exception.DuplicateUSNException;
import com.fest.exception.SeatTakenException;
import com.fest.participant.ParticipantInput;
import com.fest.participant.ParticipantValidator;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.BindException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

/**
 * Built-in HTTP server for Team 03 Tech-Fest Seat Booker featuring pre-created events/hackathons,
 * per-event eligibility criteria & pricing, mandatory college name, and UPI/Card/NetBanking checkout.
 */
public class WebServer {

    private static final int DEFAULT_PORT = 8080;

    private final FestDataStore store;
    private final TeamFee teamFee = new TeamFee();

    public WebServer() {
        this(Path.of("data", "bookings.tsv"));
    }

    public WebServer(Path storagePath) {
        this.store = new FestDataStore(storagePath);
    }

    public static void main(String[] args) throws IOException {
        WebServer app = new WebServer();
        if (args.length > 0) {
            app.start(Integer.parseInt(args[0]));
            return;
        }
        for (int port = DEFAULT_PORT; port <= DEFAULT_PORT + 10; port++) {
            try {
                app.start(port);
                return;
            } catch (BindException ignored) {
                // Try next port if busy
            }
        }
        app.start(0);
    }

    public void start(int port) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/", this::handleIndex);
        server.createContext("/api/state", this::handleGetState);
        server.createContext("/api/auth/register", this::handleAuthRegister);
        server.createContext("/api/auth/login", this::handleAuthLogin);
        server.createContext("/api/auth/logout", this::handleAuthLogout);
        server.createContext("/api/create-event", this::handleCreateEvent);
        server.createContext("/api/delete-event", this::handleDeleteEvent);
        server.createContext("/api/book-participant", this::handleBookParticipant);
        server.createContext("/api/book-team", this::handleBookTeam);
        server.createContext("/api/bulk-import", this::handleBulkImport);
        server.createContext("/api/checkin", this::handleToggleCheckIn);
        server.createContext("/api/cancel", this::handleCancelBooking);
        server.createContext("/api/reset-event", this::handleResetEvent);
        server.createContext("/api/fee", this::handleCalculateFee);
        server.createContext("/api/thread-demo", this::handleThreadDemo);
        server.createContext("/api/export.csv", this::handleExportCsv);
        server.setExecutor(Executors.newFixedThreadPool(8));
        server.start();

        int actualPort = server.getAddress().getPort();
        System.out.println("\n====================================================");
        System.out.println("  Team 03 | Tech-Fest Seat Booker");
        System.out.println("  Running link: http://localhost:" + actualPort);
        System.out.println("  Press Ctrl+C in this terminal to stop.");
        System.out.println("====================================================\n");
    }

    private void handleIndex(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendText(exchange, 405, "Method Not Allowed");
            return;
        }
        sendResponse(exchange, 200, "text/html; charset=UTF-8", buildHtml());
    }

    private void handleGetState(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
            return;
        }
        Map<String, String> query = parseQuery(exchange.getRequestURI().getRawQuery());
        String actor = currentOrganizer(exchange);
        sendJson(exchange, 200, store.buildStateJson(query.get("eventId"), actor));
    }

    private void handleAuthRegister(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
            return;
        }
        Map<String, String> params = parseFormBody(exchange);
        try {
            String username = params.getOrDefault("username", "").trim().toLowerCase();
            String password = params.getOrDefault("password", "");
            String token = store.registerOrganizer(username, password);
            setSessionCookie(exchange, token);
            sendJson(exchange, 200, "{\"ok\":true,\"username\":\"" + escapeJson(username)
                    + "\",\"message\":\"Organizer account created and signed in.\"}");
        } catch (IllegalArgumentException e) {
            sendJson(exchange, 400, "{\"ok\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
        } catch (IllegalStateException e) {
            sendJson(exchange, 500, "{\"ok\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
        }
    }

    private void handleAuthLogin(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
            return;
        }
        Map<String, String> params = parseFormBody(exchange);
        try {
            String username = params.getOrDefault("username", "").trim().toLowerCase();
            String password = params.getOrDefault("password", "");
            String token = store.loginOrganizer(username, password);
            setSessionCookie(exchange, token);
            sendJson(exchange, 200, "{\"ok\":true,\"username\":\"" + escapeJson(username)
                    + "\",\"message\":\"Signed in as " + escapeJson(username) + ".\"}");
        } catch (SecurityException e) {
            sendJson(exchange, 401, "{\"ok\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
        }
    }

    private void handleAuthLogout(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
            return;
        }
        store.logoutSession(extractSessionToken(exchange));
        clearSessionCookie(exchange);
        sendJson(exchange, 200, "{\"ok\":true,\"message\":\"Signed out.\"}");
    }

    private void handleCreateEvent(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
            return;
        }
        String actor = currentOrganizer(exchange);
        if (actor == null) {
            sendJson(exchange, 401, "{\"ok\":false,\"message\":\"Organizer sign-in required to create events.\"}");
            return;
        }
        Map<String, String> params = parseFormBody(exchange);
        try {
            String title = params.getOrDefault("title", "").trim();
            EventTrack track = EventTrack.valueOf(params.getOrDefault("track", "HACKATHON").trim().toUpperCase());
            String criteria = params.getOrDefault("criteria", "").trim();
            String schedule = params.getOrDefault("schedule", "").trim();
            int collegeFee = Integer.parseInt(params.getOrDefault("collegeFee", "0").trim());
            int externalFee = Integer.parseInt(params.getOrDefault("externalFee", "0").trim());
            int maxTeamSize = Integer.parseInt(params.getOrDefault("maxTeamSize", "4").trim());

            FestEvent ev = store.createEvent(title, track, criteria, schedule, collegeFee, externalFee, maxTeamSize, actor);
            sendJson(exchange, 200, "{\"ok\":true,\"eventId\":\"" + escapeJson(ev.id)
                    + "\",\"message\":\"Created event: " + escapeJson(ev.title) + " (" + ev.id + ").\"}");
        } catch (SecurityException e) {
            sendJson(exchange, 403, "{\"ok\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
        } catch (IllegalArgumentException e) {
            sendJson(exchange, 400, "{\"ok\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
        } catch (IllegalStateException e) {
            sendJson(exchange, 500, "{\"ok\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
        }
    }

    private void handleDeleteEvent(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
            return;
        }
        String actor = currentOrganizer(exchange);
        if (actor == null) {
            sendJson(exchange, 401, "{\"ok\":false,\"message\":\"Organizer sign-in required to delete an event.\"}");
            return;
        }
        Map<String, String> params = parseFormBody(exchange);
        String eventId = params.getOrDefault("eventId", "").trim();
        try {
            store.deleteEvent(eventId, actor);
            sendJson(exchange, 200, "{\"ok\":true,\"message\":\"Deleted event " + escapeJson(eventId) + ".\"}");
        } catch (SecurityException e) {
            sendJson(exchange, 403, "{\"ok\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
        } catch (IllegalArgumentException e) {
            sendJson(exchange, 404, "{\"ok\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
        } catch (IllegalStateException e) {
            sendJson(exchange, 500, "{\"ok\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
        }
    }

    private void handleBookParticipant(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
            return;
        }
        Map<String, String> params = parseFormBody(exchange);
        String rawInput = params.getOrDefault("rawInput", "").trim();
        String eventId = params.getOrDefault("eventId", "").trim();
        String collegeName = params.getOrDefault("collegeName", "").trim();
        String type = params.getOrDefault("type", "college").trim();
        String paymentMethod = params.getOrDefault("paymentMethod", "").trim();
        String paymentRef = params.getOrDefault("paymentRef", "").trim();

        String usn;
        String name;

        try {
            if (!rawInput.isEmpty()) {
                ParticipantInput parsed = ParticipantInput.parse(rawInput);
                usn = parsed.getUsn();
                name = parsed.getName();
            } else {
                usn = params.getOrDefault("usn", "").trim();
                name = params.getOrDefault("name", "").trim();
            }

            Integer row = parseOptionalInt(params.get("row"));
            Integer seat = parseOptionalInt(params.get("seat"));

            BookingRecord record = store.registerAndBook(
                    usn, name, collegeName, eventId, type, paymentMethod, paymentRef, row, seat);
            String json = "{\"ok\":true"
                    + ",\"message\":\"Payment successful (" + escapeJson(record.transactionId) + ")! Ticket "
                    + escapeJson(record.ticketId) + " confirmed for " + escapeJson(record.eventTitle)
                    + " (Row " + record.row + ", Seat " + record.seat + ").\""
                    + ",\"record\":" + FestDataStore.recordToJson(record) + "}";
            sendJson(exchange, 200, json);
        } catch (DuplicateUSNException e) {
            sendJson(exchange, 409, "{\"ok\":false,\"message\":\"[DuplicateUSNException] " + escapeJson(e.getMessage()) + "\"}");
        } catch (SeatTakenException e) {
            sendJson(exchange, 409, "{\"ok\":false,\"message\":\"[SeatTakenException] " + escapeJson(e.getMessage()) + "\"}");
        } catch (IllegalArgumentException e) {
            sendJson(exchange, 400, "{\"ok\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
        } catch (IllegalStateException e) {
            sendJson(exchange, 500, "{\"ok\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
        }
    }

    private void handleBookTeam(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
            return;
        }
        Map<String, String> params = parseFormBody(exchange);
        String membersData = params.getOrDefault("membersData", "");
        String eventId = params.getOrDefault("eventId", "").trim();
        String collegeName = params.getOrDefault("collegeName", "").trim();
        String type = params.getOrDefault("type", "college").trim();
        String paymentMethod = params.getOrDefault("paymentMethod", "").trim();
        String paymentRef = params.getOrDefault("paymentRef", "").trim();

        try {
            List<String[]> members = new ArrayList<>();
            for (String line : membersData.split("\\R")) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) continue;
                String[] parts = trimmed.split("\\|", -1);
                if (parts.length != 2) {
                    throw new IllegalArgumentException("Each team member must include both USN and Name.");
                }
                members.add(new String[]{parts[0].trim(), parts[1].trim()});
            }

            List<BookingRecord> created = store.registerTeam(
                    members, collegeName, eventId, type, paymentMethod, paymentRef);
            int totalPaid = 0;
            StringBuilder recsJson = new StringBuilder("[");
            for (int i = 0; i < created.size(); i++) {
                if (i > 0) recsJson.append(",");
                totalPaid += created.get(i).amountPaid;
                recsJson.append(FestDataStore.recordToJson(created.get(i)));
            }
            recsJson.append("]");

            String json = "{\"ok\":true"
                    + ",\"count\":" + created.size()
                    + ",\"totalPaid\":" + totalPaid
                    + ",\"transactionId\":\"" + escapeJson(created.get(0).transactionId) + "\""
                    + ",\"message\":\"Paid Rs. " + totalPaid + " (" + escapeJson(created.get(0).transactionId)
                    + ") and booked " + created.size() + " team members for " + escapeJson(created.get(0).eventTitle) + "!\""
                    + ",\"records\":" + recsJson + "}";
            sendJson(exchange, 200, json);
        } catch (DuplicateUSNException e) {
            sendJson(exchange, 409, "{\"ok\":false,\"message\":\"[DuplicateUSNException] " + escapeJson(e.getMessage()) + "\"}");
        } catch (SeatTakenException e) {
            sendJson(exchange, 409, "{\"ok\":false,\"message\":\"[SeatTakenException] " + escapeJson(e.getMessage()) + "\"}");
        } catch (IllegalArgumentException e) {
            sendJson(exchange, 400, "{\"ok\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
        } catch (IllegalStateException e) {
            sendJson(exchange, 500, "{\"ok\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
        }
    }

    private void handleBulkImport(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
            return;
        }
        String actor = currentOrganizer(exchange);
        if (actor == null) {
            sendJson(exchange, 401, "{\"ok\":false,\"message\":\"Organizer sign-in required.\"}");
            return;
        }
        Map<String, String> params = parseFormBody(exchange);
        String batch = params.getOrDefault("batch", "");
        String eventId = params.getOrDefault("eventId", "EVT-1");
        FestEvent ev = store.getEventOrDefault(eventId);
        if (ev == null || !ev.id.equals(eventId) || !ev.createdBy.equalsIgnoreCase(actor)) {
            sendJson(exchange, 403, "{\"ok\":false,\"message\":\"Only the event creator can bulk-import into this event.\"}");
            return;
        }
        String collegeName = params.getOrDefault("collegeName", "");
        String type = params.getOrDefault("type", "college");
        String paymentMethod = params.getOrDefault("paymentMethod", "UPI");
        String paymentRef = params.getOrDefault("paymentRef", "organizer@upi");

        List<String> results = store.bulkImport(batch, eventId, collegeName, type, paymentMethod, paymentRef);
        StringBuilder arr = new StringBuilder("[");
        for (int i = 0; i < results.size(); i++) {
            if (i > 0) arr.append(",");
            arr.append("\"").append(escapeJson(results.get(i))).append("\"");
        }
        arr.append("]");
        sendJson(exchange, 200, "{\"ok\":true,\"results\":" + arr + "}");
    }

    private void handleToggleCheckIn(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
            return;
        }
        String actor = currentOrganizer(exchange);
        if (actor == null) {
            sendJson(exchange, 401, "{\"ok\":false,\"message\":\"Organizer sign-in required.\"}");
            return;
        }
        Map<String, String> params = parseFormBody(exchange);
        String ticketId = params.getOrDefault("ticketId", "").trim();
        try {
            BookingRecord rec = store.toggleCheckIn(ticketId, actor);
            String state = rec.checkedIn ? "Checked In" : "Registered";
            sendJson(exchange, 200, "{\"ok\":true,\"message\":\"" + escapeJson(rec.ticketId) + " marked " + state + ".\"}");
        } catch (SecurityException e) {
            sendJson(exchange, 403, "{\"ok\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
        } catch (IllegalArgumentException e) {
            sendJson(exchange, 404, "{\"ok\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
        } catch (IllegalStateException e) {
            sendJson(exchange, 500, "{\"ok\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
        }
    }

    private void handleCancelBooking(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
            return;
        }
        String actor = currentOrganizer(exchange);
        if (actor == null) {
            sendJson(exchange, 401, "{\"ok\":false,\"message\":\"Organizer sign-in required.\"}");
            return;
        }
        Map<String, String> params = parseFormBody(exchange);
        String ticketId = params.getOrDefault("ticketId", "").trim();
        try {
            BookingRecord rec = store.cancelBooking(ticketId, actor);
            sendJson(exchange, 200, "{\"ok\":true,\"message\":\"Cancelled " + escapeJson(rec.ticketId)
                    + " and released " + escapeJson(rec.eventTitle) + " Row " + rec.row + ", Seat " + rec.seat + ".\"}");
        } catch (SecurityException e) {
            sendJson(exchange, 403, "{\"ok\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
        } catch (IllegalArgumentException e) {
            sendJson(exchange, 404, "{\"ok\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
        } catch (IllegalStateException e) {
            sendJson(exchange, 500, "{\"ok\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
        }
    }

    private void handleResetEvent(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
            return;
        }
        String actor = currentOrganizer(exchange);
        if (actor == null) {
            sendJson(exchange, 401, "{\"ok\":false,\"message\":\"Organizer sign-in required.\"}");
            return;
        }
        Map<String, String> params = parseFormBody(exchange);
        String eventId = params.getOrDefault("eventId", "EVT-1").trim();
        try {
            store.resetEvent(eventId, actor);
            sendJson(exchange, 200, "{\"ok\":true,\"message\":\"Cleared all seats & bookings for event " + escapeJson(eventId) + ".\"}");
        } catch (SecurityException e) {
            sendJson(exchange, 403, "{\"ok\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
        } catch (IllegalArgumentException e) {
            sendJson(exchange, 404, "{\"ok\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
        } catch (IllegalStateException e) {
            sendJson(exchange, 500, "{\"ok\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
        }
    }

    private void handleCalculateFee(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
            return;
        }
        Map<String, String> query = parseQuery(exchange.getRequestURI().getRawQuery());
        try {
            int members = Integer.parseInt(query.getOrDefault("members", "-1"));
            if (members < 0) {
                sendJson(exchange, 400, "{\"ok\":false,\"message\":\"Number of members cannot be negative.\"}");
                return;
            }
            int total = teamFee.calculateFee(members);
            sendJson(exchange, 200, "{\"ok\":true,\"members\":" + members + ",\"total\":" + total + "}");
        } catch (NumberFormatException e) {
            sendJson(exchange, 400, "{\"ok\":false,\"message\":\"Members must be a whole number.\"}");
        }
    }

    private void handleThreadDemo(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
            return;
        }
        Map<String, String> params = parseFormBody(exchange);
        String rawNames = params.getOrDefault("names", "Ananya, Rahul, Priya");
        int seats;
        try {
            seats = Integer.parseInt(params.getOrDefault("seats", "2").trim());
        } catch (NumberFormatException e) {
            sendJson(exchange, 400, "{\"ok\":false,\"message\":\"Available seats must be a whole number.\"}");
            return;
        }
        if (seats < 1 || seats > 10) {
            sendJson(exchange, 400, "{\"ok\":false,\"message\":\"Available seats must be between 1 and 10.\"}");
            return;
        }

        List<String> participantNames = new ArrayList<>();
        try {
            for (String token : rawNames.split(",")) {
                String trimmed = token.trim();
                if (trimmed.isEmpty()) continue;
                ParticipantValidator.validateName(trimmed);
                participantNames.add(trimmed);
            }
            if (participantNames.size() < 2) {
                throw new IllegalArgumentException("Enter at least 2 participant names separated by commas.");
            }
            if (participantNames.size() > 15) {
                throw new IllegalArgumentException("Please enter at most 15 participant names at a time.");
            }
        } catch (IllegalArgumentException e) {
            sendJson(exchange, 400, "{\"ok\":false,\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
            return;
        }

        List<String> logs = runThreadRaceDemo(participantNames, seats);
        StringBuilder arr = new StringBuilder("[");
        for (int i = 0; i < logs.size(); i++) {
            if (i > 0) arr.append(",");
            arr.append("\"").append(escapeJson(logs.get(i))).append("\"");
        }
        arr.append("]");
        sendJson(exchange, 200, "{\"ok\":true,\"logs\":" + arr + "}");
    }

    private void handleExportCsv(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendText(exchange, 405, "Method Not Allowed");
            return;
        }
        String actor = currentOrganizer(exchange);
        if (actor == null) {
            sendText(exchange, 401, "Organizer sign-in required to export registrations.");
            return;
        }
        exchange.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"techfest_bookings.csv\"");
        sendResponse(exchange, 200, "text/csv; charset=UTF-8", store.exportCsv(actor));
    }

    private String currentOrganizer(HttpExchange exchange) {
        return store.getOrganizerForSession(extractSessionToken(exchange));
    }

    private static String extractSessionToken(HttpExchange exchange) {
        String headerToken = exchange.getRequestHeaders().getFirst("X-Session-Token");
        if (headerToken != null && !headerToken.trim().isEmpty()) {
            return headerToken.trim();
        }
        List<String> cookies = exchange.getRequestHeaders().get("Cookie");
        if (cookies == null) return null;
        for (String header : cookies) {
            for (String part : header.split(";")) {
                String[] kv = part.trim().split("=", 2);
                if (kv.length == 2 && "TF_SESSION".equals(kv[0].trim())) {
                    return kv[1].trim();
                }
            }
        }
        return null;
    }

    private static void setSessionCookie(HttpExchange exchange, String token) {
        exchange.getResponseHeaders().add("Set-Cookie", "TF_SESSION=" + token + "; Path=/; HttpOnly; SameSite=Lax");
    }

    private static void clearSessionCookie(HttpExchange exchange) {
        exchange.getResponseHeaders().add("Set-Cookie", "TF_SESSION=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax");
    }

    private synchronized List<String> runThreadRaceDemo(List<String> participantNames, int initialSeats) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        PrintStream originalOut = System.out;
        PrintStream capture = new PrintStream(baos, true, StandardCharsets.UTF_8);
        System.setOut(capture);
        try {
            RegistrationDesk desk = new RegistrationDesk(initialSeats);
            List<Thread> workers = new ArrayList<>();
            for (String participantName : participantNames) {
                workers.add(new Thread(() -> {
                    try {
                        desk.bookSeat(participantName);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }));
            }

            int releasesNeeded = Math.max(0, participantNames.size() - initialSeats);
            Thread release = new Thread(() -> {
                try {
                    for (int i = 0; i < releasesNeeded; i++) {
                        Thread.sleep(250);
                        desk.cancelSeat();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });

            for (Thread t : workers) t.start();
            if (releasesNeeded > 0) release.start();

            for (Thread t : workers) t.join();
            if (releasesNeeded > 0) release.join();
            System.out.println("All " + participantNames.size() + " booking operations completed.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            System.setOut(originalOut);
            capture.flush();
        }

        String raw = baos.toString(StandardCharsets.UTF_8);
        List<String> lines = new ArrayList<>();
        for (String line : raw.split("\\R")) {
            if (!line.trim().isEmpty()) {
                lines.add(line.trim());
            }
        }
        return lines;
    }

    private static Integer parseOptionalInt(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        return Integer.valueOf(value.trim());
    }

    private Map<String, String> parseFormBody(HttpExchange exchange) throws IOException {
        try (InputStream is = exchange.getRequestBody()) {
            String body = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            return parseQuery(body);
        }
    }

    private Map<String, String> parseQuery(String raw) {
        Map<String, String> map = new HashMap<>();
        if (raw == null || raw.isEmpty()) {
            return map;
        }
        for (String pair : raw.split("&")) {
            int idx = pair.indexOf('=');
            String key = idx >= 0 ? pair.substring(0, idx) : pair;
            String val = idx >= 0 ? pair.substring(idx + 1) : "";
            map.put(
                    URLDecoder.decode(key, StandardCharsets.UTF_8),
                    URLDecoder.decode(val, StandardCharsets.UTF_8)
            );
        }
        return map;
    }

    private void sendJson(HttpExchange exchange, int status, String json) throws IOException {
        sendResponse(exchange, status, "application/json; charset=UTF-8", json);
    }

    private void sendText(HttpExchange exchange, int status, String text) throws IOException {
        sendResponse(exchange, status, "text/plain; charset=UTF-8", text);
    }

    private void sendResponse(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static String escapeJson(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r");
    }

    private String buildHtml() {
        return """
                <!DOCTYPE html>
                <html lang="en">
                <head>
                  <meta charset="UTF-8" />
                  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                  <title>TechFest 2026 | Events, Seat Booking & Online Payment</title>
                  <style>
                    :root {
                      --bg: #f8fafc;
                      --surface: #ffffff;
                      --border: #e2e8f0;
                      --text: #0f172a;
                      --muted: #64748b;
                      --primary: #4f46e5;
                      --primary-hover: #4338ca;
                      --primary-soft: #eef2ff;
                      --teal: #0f766e;
                      --ok: #15803d;
                      --ok-bg: #dcfce7;
                      --err: #b91c1c;
                      --err-bg: #fee2e2;
                    }
                    * { box-sizing: border-box; }
                    body {
                      margin: 0;
                      background: var(--bg);
                      color: var(--text);
                      font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif;
                      line-height: 1.5;
                    }
                    header {
                      background: var(--surface);
                      border-bottom: 1px solid var(--border);
                      position: sticky;
                      top: 0;
                      z-index: 30;
                    }
                    .nav-wrap {
                      max-width: 1220px;
                      margin: 0 auto;
                      padding: 14px 20px;
                      display: flex;
                      flex-wrap: wrap;
                      align-items: center;
                      justify-content: space-between;
                      gap: 14px;
                    }
                    .brand { display: flex; align-items: center; gap: 12px; }
                    .brand-badge {
                      width: 38px; height: 38px; border-radius: 10px;
                      background: linear-gradient(135deg, var(--primary), var(--teal));
                      color: #fff; font-weight: 800; display: grid; place-items: center; font-size: 0.95rem;
                    }
                    .brand h1 { margin: 0; font-size: 1.12rem; font-weight: 700; }
                    .brand p { margin: 0; font-size: 0.8rem; color: var(--muted); }
                    .nav-tabs { display: flex; gap: 6px; flex-wrap: wrap; }
                    .nav-tab {
                      border: 1px solid transparent;
                      background: transparent;
                      color: var(--muted);
                      padding: 8px 14px;
                      border-radius: 8px;
                      font-weight: 600;
                      font-size: 0.88rem;
                      cursor: pointer;
                    }
                    .nav-tab:hover { background: #f1f5f9; color: var(--text); }
                    .nav-tab.active { background: var(--primary-soft); color: var(--primary); border-color: #c7d2fe; }
                    .btn-outline {
                      padding: 8px 13px; border-radius: 8px; border: 1px solid var(--border);
                      background: var(--surface); color: var(--text); font-weight: 600; font-size: 0.84rem;
                      cursor: pointer; text-decoration: none;
                    }
                    main { max-width: 1220px; margin: 24px auto; padding: 0 20px 56px; }
                    .page { display: none; }
                    .page.active { display: block; }
                    .two-col { display: grid; grid-template-columns: 1.25fr 1fr; gap: 22px; align-items: start; }
                    @media (max-width: 920px) { .two-col { grid-template-columns: 1fr; } }
                    .card {
                      background: var(--surface);
                      border: 1px solid var(--border);
                      border-radius: 14px;
                      padding: 22px;
                      box-shadow: 0 1px 3px rgba(15, 23, 42, 0.04);
                      margin-bottom: 18px;
                    }
                    .step-title { display: flex; align-items: center; gap: 10px; margin: 0 0 6px; font-size: 1.05rem; font-weight: 700; }
                    .step-num {
                      width: 24px; height: 24px; border-radius: 999px;
                      background: var(--primary); color: #fff; font-size: 0.78rem;
                      display: inline-grid; place-items: center; font-weight: 700;
                    }
                    .subtext { margin: 0 0 14px; color: var(--muted); font-size: 0.87rem; }
                    .event-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(245px, 1fr)); gap: 12px; margin-bottom: 18px; }
                    .event-card {
                      text-align: left; padding: 14px; border-radius: 11px;
                      border: 1.5px solid var(--border); background: #fff; cursor: pointer;
                      transition: all 0.12s ease; display: flex; flex-direction: column; gap: 6px;
                    }
                    .event-card:hover { border-color: #a5b4fc; transform: translateY(-1px); }
                    .event-card.active { border-color: var(--primary); background: var(--primary-soft); }
                    .event-top { display: flex; justify-content: space-between; align-items: center; gap: 8px; }
                    .track-pill { font-size: 0.7rem; font-weight: 700; padding: 2px 8px; border-radius: 999px; background: #e2e8f0; color: #334155; }
                    .event-card.active .track-pill { background: var(--primary); color: #fff; }
                    .event-title { font-weight: 700; font-size: 0.96rem; color: var(--text); }
                    .event-criteria { font-size: 0.79rem; color: var(--muted); line-height: 1.38; }
                    .event-fees { font-size: 0.8rem; font-weight: 700; color: var(--teal); margin-top: auto; padding-top: 4px; }
                    .criteria-banner {
                      background: #f8fafc; border: 1px solid var(--border); border-left: 4px solid var(--primary);
                      border-radius: 8px; padding: 12px 14px; margin-bottom: 14px; font-size: 0.85rem;
                    }
                    .stage {
                      text-align: center; font-size: 0.74rem; font-weight: 700; letter-spacing: 0.16em;
                      color: var(--muted); background: #f1f5f9; border-radius: 999px; padding: 6px;
                      margin-bottom: 14px; border: 1px solid var(--border);
                    }
                    .seat-row { display: grid; grid-template-columns: 52px repeat(6, 1fr); gap: 8px; align-items: center; margin-bottom: 8px; }
                    .row-label { font-size: 0.78rem; font-weight: 700; color: var(--muted); }
                    .seat {
                      padding: 10px 4px; border-radius: 8px; border: 1px solid var(--border);
                      font-weight: 700; font-size: 0.8rem; cursor: pointer;
                    }
                    .seat.free { background: #f0fdf4; color: #166534; border-color: #bbf7d0; }
                    .seat.selected { background: var(--primary); color: #fff; border-color: var(--primary); }
                    .seat.booked { background: #fef2f2; color: #991b1b; border-color: #fecaca; }
                    .seat.checked { background: #fffbeb; color: #92400e; border-color: #fde68a; }
                    .legend { display: flex; gap: 14px; flex-wrap: wrap; font-size: 0.8rem; color: var(--muted); margin-top: 10px; }
                    .legend span { display: inline-flex; align-items: center; gap: 6px; }
                    .dot { width: 12px; height: 12px; border-radius: 4px; display: inline-block; }
                    label { display: block; font-size: 0.83rem; font-weight: 600; margin: 11px 0 4px; color: var(--text); }
                    input, select, textarea {
                      width: 100%; padding: 9px 11px; border-radius: 8px;
                      border: 1px solid var(--border); font-size: 0.91rem; font-family: inherit;
                      background: #fff; color: var(--text);
                    }
                    input:focus, select:focus, textarea:focus {
                      outline: none; border-color: var(--primary); box-shadow: 0 0 0 3px rgba(79,70,229,0.12);
                    }
                    input.invalid { border-color: var(--err); background: #fffafa; }
                    .field-err { color: var(--err); font-size: 0.78rem; margin-top: 3px; min-height: 1em; font-weight: 500; }
                    .btn-primary {
                      width: 100%; padding: 11px 16px; border: none; border-radius: 9px;
                      background: var(--primary); color: #fff; font-weight: 700; font-size: 0.94rem;
                      cursor: pointer; margin-top: 14px;
                    }
                    .btn-primary:hover { background: var(--primary-hover); }
                    .btn-sm {
                      padding: 7px 12px; border-radius: 7px; border: 1px solid var(--border);
                      background: #fff; color: var(--text); font-weight: 600; font-size: 0.82rem; cursor: pointer;
                    }
                    .btn-danger {
                      padding: 7px 12px; border-radius: 7px; border: 1px solid #fecaca;
                      background: #fef2f2; color: var(--err); font-weight: 600; font-size: 0.82rem; cursor: pointer;
                    }
                    .seat-pill {
                      display: flex; align-items: center; justify-content: space-between;
                      padding: 9px 12px; border-radius: 8px; background: var(--primary-soft);
                      border: 1px solid #c7d2fe; font-size: 0.85rem; margin-top: 10px;
                    }
                    .fee-summary {
                      margin-top: 12px; padding: 12px; border-radius: 9px; background: #f0fdfa;
                      border: 1px solid #99f6e4; display: flex; justify-content: space-between; align-items: center;
                      font-size: 0.92rem; font-weight: 700; color: var(--teal);
                    }
                    .alert { margin-top: 12px; padding: 10px 12px; border-radius: 8px; font-size: 0.86rem; font-weight: 600; display: none; }
                    .alert.ok { display: block; background: var(--ok-bg); color: var(--ok); }
                    .alert.err { display: block; background: var(--err-bg); color: var(--err); }
                    .stats { display: grid; grid-template-columns: repeat(auto-fit, minmax(200px, 1fr)); gap: 14px; margin-bottom: 18px; }
                    .stat-card { background: var(--surface); border: 1px solid var(--border); border-radius: 12px; padding: 16px; }
                    .stat-label { font-size: 0.76rem; text-transform: uppercase; letter-spacing: 0.05em; color: var(--muted); font-weight: 700; }
                    .stat-value { font-size: 1.65rem; font-weight: 800; margin-top: 4px; }
                    .row-2 { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
                    .row-3 { display: grid; grid-template-columns: 1fr 1fr 1fr; gap: 10px; }
                    @media (max-width: 600px) { .row-2, .row-3 { grid-template-columns: 1fr; } }
                    .member-row {
                      display: grid; grid-template-columns: 1fr 1fr auto; gap: 10px; align-items: start;
                      padding: 12px; border: 1px solid var(--border); border-radius: 10px; margin-bottom: 10px; background: #fafbff;
                    }
                    @media (max-width: 640px) { .member-row { grid-template-columns: 1fr; } }
                    table.dir { width: 100%; border-collapse: collapse; font-size: 0.86rem; margin-top: 12px; }
                    table.dir th, table.dir td { padding: 10px 8px; border-bottom: 1px solid var(--border); text-align: left; }
                    table.dir th { font-size: 0.75rem; text-transform: uppercase; letter-spacing: 0.04em; color: var(--muted); background: #f8fafc; }
                    .badge { display: inline-block; padding: 3px 9px; border-radius: 999px; font-size: 0.75rem; font-weight: 700; }
                    .badge.ok { background: var(--ok-bg); color: var(--ok); }
                    .badge.wait { background: #e2e8f0; color: #334155; }
                    .log-box {
                      background: #0f172a; color: #e2e8f0; border-radius: 10px; padding: 14px;
                      font-family: Consolas, monospace; font-size: 0.84rem; min-height: 120px;
                      white-space: pre-line; margin-top: 12px;
                    }
                    .modal-backdrop {
                      position: fixed; inset: 0; background: rgba(15, 23, 42, 0.58);
                      display: none; align-items: center; justify-content: center; padding: 16px; z-index: 60;
                    }
                    .modal-box {
                      background: #fff; max-width: 460px; width: 100%; border-radius: 14px;
                      padding: 22px; box-shadow: 0 20px 45px rgba(0,0,0,0.25);
                    }
                    .pay-tabs { display: grid; grid-template-columns: repeat(3, 1fr); gap: 8px; margin: 12px 0; }
                    .pay-tab {
                      padding: 9px 6px; border: 1.5px solid var(--border); border-radius: 8px;
                      background: #fff; font-weight: 700; font-size: 0.83rem; cursor: pointer;
                    }
                    .pay-tab.active { border-color: var(--primary); background: var(--primary-soft); color: var(--primary); }
                    .upi-apps { display: flex; gap: 6px; flex-wrap: wrap; margin-top: 8px; }
                    .ticket { border: 2px dashed var(--primary); }
                    .ticket-row { display: flex; justify-content: space-between; gap: 12px; padding: 6px 0; border-bottom: 1px solid #f1f5f9; font-size: 0.88rem; }
                    @media print {
                      body * { visibility: hidden; }
                      #ticketModal, #ticketModal * { visibility: visible; }
                      #ticketModal { position: static; background: none; display: block !important; }
                      .no-print { display: none !important; }
                    }
                  </style>
                </head>
                <body>
                  <header>
                    <div class="nav-wrap">
                      <div class="brand">
                        <div class="brand-badge">TF</div>
                        <div>
                          <h1>TechFest 2026 Portal</h1>
                          <p>Events &bull; Hackathons &bull; Seat Booking &bull; Online Payment</p>
                        </div>
                      </div>
                      <nav class="nav-tabs">
                        <button id="nav-book" class="nav-tab active" onclick="showPage('book', this)">Book &amp; Pay</button>
                        <button id="nav-create" class="nav-tab" style="display:none;" onclick="showPage('create', this)">Event Creator</button>
                        <button id="nav-manage" class="nav-tab" style="display:none;" onclick="showPage('manage', this)">My Registrations</button>
                      </nav>
                      <div style="display:flex;gap:8px;align-items:center;flex-wrap:wrap;">
                        <span id="dbBadge" class="badge wait" title="Database status">Checking DB...</span>
                        <a id="exportCsvBtn" class="btn-outline" style="display:none;" href="/api/export.csv">Export CSV</a>
                        <span id="orgBadge" class="badge ok" style="display:none;"></span>
                        <button id="loginOpenBtn" class="btn-outline" onclick="openAuthModal()">Organizer Login</button>
                        <button id="logoutBtn" class="btn-outline" style="display:none;" onclick="logoutOrganizer()">Sign Out</button>
                      </div>
                    </div>
                  </header>

                  <main>
                    <!-- PAGE 1: CREATE EVENT -->
                    <section id="page-create" class="page">
                      <div class="card">
                        <h2 class="step-title"><span class="step-num">+</span> Create New Event / Hackathon</h2>
                        <p class="subtext">Create an event here first. Once created, participants can pick seats, enter their college name, and pay online to register.</p>
                        <div class="row-3">
                          <div>
                            <label for="newTitle">Event / Hackathon Name *</label>
                            <input id="newTitle" placeholder="e.g. CodeSprint 24-Hr Hackathon" />
                          </div>
                          <div>
                            <label for="newTrack">Category</label>
                            <select id="newTrack">
                              <option value="HACKATHON">HACKATHON</option>
                              <option value="LAN_GAMING">LAN_GAMING</option>
                              <option value="ROBO_RACE">ROBO_RACE</option>
                              <option value="UI_UX">UI_UX</option>
                            </select>
                          </div>
                          <div>
                            <label for="newSchedule">Date, Time &amp; Venue</label>
                            <input id="newSchedule" placeholder="e.g. Day 1 • 9:00 AM • Main Auditorium" />
                          </div>
                        </div>
                        <div class="row-3">
                          <div>
                            <label for="newCollegeFee">College Student Fee (Rs.) *</label>
                            <input id="newCollegeFee" type="number" min="0" value="300" />
                          </div>
                          <div>
                            <label for="newExternalFee">External Student Fee (Rs.) *</label>
                            <input id="newExternalFee" type="number" min="0" value="600" />
                          </div>
                          <div>
                            <label for="newMaxTeam">Max Team Size *</label>
                            <input id="newMaxTeam" type="number" min="1" max="10" value="4" />
                          </div>
                        </div>
                        <label for="newCriteria">Eligibility Criteria &amp; Rules *</label>
                        <input id="newCriteria" placeholder="e.g. Teams of 2-4; carry college ID and laptops." />
                        <button class="btn-primary" style="max-width:260px;" onclick="createNewEvent()">Create Event</button>
                        <div id="createEventAlert" class="alert"></div>
                      </div>

                      <div class="card">
                        <h2 class="step-title">Created Events</h2>
                        <p class="subtext">All active events created by the organizer.</p>
                        <div id="createdEventsList" class="event-grid" style="margin-bottom:0;"></div>
                      </div>
                    </section>

                    <!-- PAGE 2: BOOK & PAY -->
                    <section id="page-book" class="page active">
                      <div id="noEventsBanner" class="card" style="display:none;text-align:center;padding:38px 24px;">
                        <h2 style="margin:0 0 8px;">No Events Open for Registration Yet</h2>
                        <p class="subtext" style="max-width:520px;margin:0 auto 18px;">Only authorized Event Creators can create events. Sign in as an Organizer to create an event, or check back once events are published.</p>
                        <button id="emptyActionBtn" class="btn-primary" style="max-width:240px;margin:0 auto;" onclick="handleEmptyEventAction()">Organizer Login</button>
                      </div>
                      <div id="bookContent" class="two-col">
                        <div>
                          <div class="card">
                            <h2 class="step-title"><span class="step-num">1</span> Choose Event / Hackathon</h2>
                            <p class="subtext">Each event has its own eligibility criteria, registration fee, and dedicated seats.</p>
                            <div id="eventCards" class="event-grid"></div>
                            <div id="selectedEventCriteria" class="criteria-banner"></div>

                            <h2 class="step-title"><span class="step-num">2</span> Pick Your Seat</h2>
                            <p class="subtext">Click any green seat to reserve it, or leave on auto-assign.</p>
                            <div class="stage">STAGE / VENUE FRONT</div>
                            <div id="seatGrid"></div>
                            <div class="legend">
                              <span><i class="dot" style="background:#f0fdf4;border:1px solid #bbf7d0"></i> Available</span>
                              <span><i class="dot" style="background:var(--primary)"></i> Selected</span>
                              <span><i class="dot" style="background:#fef2f2;border:1px solid #fecaca"></i> Booked</span>
                              <span><i class="dot" style="background:#fffbeb;border:1px solid #fde68a"></i> Checked In</span>
                            </div>
                            <div id="seatDetail" class="alert" style="display:none;background:#f8fafc;border:1px solid var(--border);color:var(--text);"></div>
                          </div>
                        </div>

                        <div>
                          <div class="card">
                            <h2 class="step-title"><span class="step-num">3</span> Participant Details &amp; Pay</h2>
                            <p class="subtext">College name is mandatory. Registration completes after online payment.</p>

                            <div class="pay-tabs" style="grid-template-columns:1fr 1fr;margin-top:4px;">
                              <button type="button" id="modeSingleBtn" class="pay-tab active" onclick="setBookingMode('single')">Individual</button>
                              <button type="button" id="modeTeamBtn" class="pay-tab" onclick="setBookingMode('team')">Team Registration</button>
                            </div>

                            <div id="singleModeFields">
                              <div class="seat-pill">
                                <span>Seat: <strong id="selectedSeatLabel">Auto-assign next available seat</strong></span>
                                <button type="button" class="btn-sm" onclick="clearSelectedSeat()">Auto</button>
                              </div>

                              <label for="singleName">Full Name *</label>
                              <input id="singleName" placeholder="e.g. Ananya Sharma" oninput="validateNameInput(this, 'singleNameErr')" />
                              <div id="singleNameErr" class="field-err"></div>

                              <label for="singleUsn">University USN *</label>
                              <input id="singleUsn" placeholder="e.g. 4MW24CS045" oninput="validateUsnInput(this, 'singleUsnErr')" />
                              <div id="singleUsnErr" class="field-err"></div>

                              <label for="singleCollege">College Name *</label>
                              <input id="singleCollege" placeholder="e.g. SMVITM Bantakal" oninput="validateCollegeInput(this, 'singleCollegeErr')" />
                              <div id="singleCollegeErr" class="field-err"></div>

                              <label for="singleType">Participant Category *</label>
                              <select id="singleType" onchange="updateSingleFeeBanner()">
                                <option value="college">College Student</option>
                                <option value="external">External Student</option>
                              </select>

                              <div class="fee-summary">
                                <span>Registration Fee</span>
                                <span id="singleFeeAmount">Rs. 0</span>
                              </div>

                              <button class="btn-primary" onclick="openSinglePayment()">Proceed to Online Payment</button>
                              <div id="singleAlert" class="alert"></div>
                            </div>

                            <div id="teamModeFields" style="display:none;">
                              <label for="teamCollege">College Name *</label>
                              <input id="teamCollege" placeholder="e.g. SMVITM Bantakal" oninput="validateCollegeInput(this, 'teamCollegeErr')" />
                              <div id="teamCollegeErr" class="field-err"></div>

                              <label for="teamType">Participant Category *</label>
                              <select id="teamType" onchange="updateTeamSummary()">
                                <option value="college">College Student</option>
                                <option value="external">External Student</option>
                              </select>

                              <div style="margin-top:12px;" id="teamMembersContainer"></div>
                              <button type="button" class="btn-sm" onclick="addTeamMemberRow()">+ Add Team Member</button>

                              <div class="fee-summary">
                                <span id="teamFeeBreakdown">Total Team Fee</span>
                                <span id="teamFeeAmount">Rs. 0</span>
                              </div>

                              <button class="btn-primary" onclick="openTeamPayment()">Proceed to Pay Team Fee</button>
                              <div id="teamAlert" class="alert"></div>
                            </div>
                          </div>
                        </div>
                      </div>
                    </section>

                    <!-- PAGE 3: REGISTRATIONS & CHECK-IN -->
                    <section id="page-manage" class="page">
                      <div class="stats">
                        <div class="stat-card"><div class="stat-label">Active Events</div><div id="stEvents" class="stat-value">0</div></div>
                        <div class="stat-card"><div class="stat-label">Total Paid Registrations</div><div id="stTotal" class="stat-value">0</div></div>
                        <div class="stat-card"><div class="stat-label">Checked In at Gate</div><div id="stChecked" class="stat-value">0</div></div>
                        <div class="stat-card"><div class="stat-label">Total Revenue Paid</div><div id="stRevenue" class="stat-value">Rs. 0</div></div>
                      </div>

                      <div class="card">
                        <div style="display:flex;flex-wrap:wrap;justify-content:space-between;align-items:center;gap:10px;">
                          <div>
                            <h2 style="margin:0;font-size:1.05rem;">Paid Registrations &amp; Gate Check-In</h2>
                            <p class="subtext" style="margin:2px 0 0;">Search participants, check them in at the gate, print entry passes, or release seats.</p>
                          </div>
                          <button class="btn-danger" onclick="resetCurrentEvent()">Clear Selected Event Bookings</button>
                        </div>

                        <div class="row-2" style="margin-top:14px;">
                          <input id="searchBox" placeholder="Search Ticket, TXN, Name, USN, or College..." oninput="renderDirectory()" />
                          <select id="filterEvent" onchange="renderDirectory()"></select>
                        </div>

                        <div style="overflow-x:auto;">
                          <table class="dir">
                            <thead>
                              <tr>
                                <th>Ticket &amp; TXN</th>
                                <th>Participant &amp; College</th>
                                <th>Event &amp; Seat</th>
                                <th>Payment</th>
                                <th>Status</th>
                                <th>Actions</th>
                              </tr>
                            </thead>
                            <tbody id="dirBody"></tbody>
                          </table>
                        </div>
                      </div>
                    </section>
                  </main>

                  <!-- ONLINE PAYMENT MODAL -->
                  <div id="payModal" class="modal-backdrop" onclick="if(event.target===this) closePayModal()">
                    <div class="modal-box">
                      <h3 style="margin:0 0 4px;">Complete Online Payment</h3>
                      <div id="paySummary" style="font-size:0.86rem;color:var(--muted);margin-bottom:10px;"></div>

                      <div class="pay-tabs">
                        <button type="button" class="pay-tab active" onclick="setPayMethod('UPI', this)">UPI</button>
                        <button type="button" class="pay-tab" onclick="setPayMethod('CARD', this)">Debit / Credit Card</button>
                        <button type="button" class="pay-tab" onclick="setPayMethod('NETBANKING', this)">Net Banking</button>
                      </div>

                      <div id="pay-UPI">
                        <label for="upiId">Enter UPI ID *</label>
                        <input id="upiId" placeholder="e.g. ananya@okicici or 9876543210@ybl" />
                        <div class="upi-apps">
                          <button type="button" class="btn-sm" onclick="appendUpi('@okicici')">GPay (@okicici)</button>
                          <button type="button" class="btn-sm" onclick="appendUpi('@ybl')">PhonePe (@ybl)</button>
                          <button type="button" class="btn-sm" onclick="appendUpi('@paytm')">Paytm (@paytm)</button>
                        </div>
                      </div>

                      <div id="pay-CARD" style="display:none;">
                        <label for="cardNum">16-Digit Card Number *</label>
                        <input id="cardNum" maxlength="19" placeholder="4242 4242 4242 4242" />
                        <div class="row-2">
                          <div>
                            <label for="cardExp">Expiry (MM/YY) *</label>
                            <input id="cardExp" maxlength="5" placeholder="08/28" />
                          </div>
                          <div>
                            <label for="cardCvv">CVV *</label>
                            <input id="cardCvv" type="password" maxlength="3" placeholder="123" />
                          </div>
                        </div>
                      </div>

                      <div id="pay-NETBANKING" style="display:none;">
                        <label for="bankName">Select Bank *</label>
                        <select id="bankName">
                          <option value="State Bank of India">State Bank of India (SBI)</option>
                          <option value="HDFC Bank">HDFC Bank</option>
                          <option value="ICICI Bank">ICICI Bank</option>
                          <option value="Axis Bank">Axis Bank</option>
                          <option value="Canara Bank">Canara Bank</option>
                        </select>
                      </div>

                      <div id="payAlert" class="alert"></div>
                      <div style="display:flex;gap:10px;margin-top:16px;">
                        <button id="payConfirmBtn" class="btn-primary" style="margin-top:0;" onclick="confirmPayment()">Pay &amp; Register</button>
                        <button type="button" class="btn-sm" onclick="closePayModal()">Cancel</button>
                      </div>
                    </div>
                  </div>

                  <!-- ORGANIZER AUTH MODAL -->
                  <div id="authModal" class="modal-backdrop" onclick="if(event.target===this) closeAuthModal()">
                    <div class="modal-box">
                      <h3 style="margin:0 0 4px;">Event Creator / Organizer Access</h3>
                      <div style="font-size:0.84rem;color:var(--muted);margin-bottom:10px;">Only signed-in organizers can create events, manage check-ins, or delete events they created.</div>

                      <div class="pay-tabs" style="grid-template-columns:1fr 1fr;">
                        <button type="button" id="authTabLogin" class="pay-tab active" onclick="setAuthMode('login')">Sign In</button>
                        <button type="button" id="authTabReg" class="pay-tab" onclick="setAuthMode('register')">Register Organizer</button>
                      </div>

                      <label for="authUsername">Organizer Username *</label>
                      <input id="authUsername" placeholder="e.g. organizer1 (3-24 letters/digits)" />

                      <label for="authPassword">Password *</label>
                      <input id="authPassword" type="password" placeholder="Minimum 6 characters" />

                      <div id="authAlert" class="alert"></div>
                      <div style="display:flex;gap:10px;margin-top:16px;">
                        <button id="authSubmitBtn" class="btn-primary" style="margin-top:0;" onclick="submitAuth()">Sign In</button>
                        <button type="button" class="btn-sm" onclick="closeAuthModal()">Cancel</button>
                      </div>
                    </div>
                  </div>

                  <!-- PRINTABLE ENTRY PASS MODAL -->
                  <div id="ticketModal" class="modal-backdrop" onclick="if(event.target===this) closeTicket()">
                    <div class="modal-box ticket">
                      <h3 style="margin:0 0 2px;color:var(--primary);">TECHFEST 2026 ENTRY PASS</h3>
                      <div style="font-size:0.8rem;color:var(--muted);margin-bottom:14px;">Payment Verified &bull; Confirmed Seat Pass</div>
                      <div id="ticketBody"></div>
                      <div style="display:flex;gap:10px;margin-top:16px;" class="no-print">
                        <button class="btn-primary" style="margin-top:0;" onclick="window.print()">Print / Save PDF</button>
                        <button class="btn-sm" onclick="closeTicket()">Close</button>
                      </div>
                    </div>
                  </div>

                  <script>
                    const NAME_PATTERN = /^[A-Za-z]+(\\s+[A-Za-z]+)*$/;
                    const USN_PATTERN = /^[A-Za-z0-9]{4,20}$/;

                    let currentEventId = '';
                    let selectedSeat = null;
                    let appState = null;
                    let pendingPaymentMode = null;
                    let pendingPayload = null;
                    let activePayMethod = 'UPI';
                    let activeAuthMode = 'login';

                    function showPage(id, tabBtn) {
                      if ((id === 'create' || id === 'manage') && (!appState || !appState.organizer)) {
                        openAuthModal();
                        return;
                      }
                      document.querySelectorAll('.page').forEach(p => p.classList.remove('active'));
                      document.querySelectorAll('.nav-tab').forEach(b => b.classList.remove('active'));
                      document.getElementById('page-' + id).classList.add('active');
                      if (tabBtn) tabBtn.classList.add('active');
                    }

                    function handleEmptyEventAction() {
                      if (appState && appState.organizer) {
                        showPage('create', document.getElementById('nav-create'));
                      } else {
                        openAuthModal();
                      }
                    }

                    function openAuthModal() {
                      clearAlert('authAlert');
                      document.getElementById('authModal').style.display = 'flex';
                    }

                    function closeAuthModal() {
                      document.getElementById('authModal').style.display = 'none';
                    }

                    function setAuthMode(mode) {
                      activeAuthMode = mode;
                      const isReg = mode === 'register';
                      document.getElementById('authTabLogin').classList.toggle('active', !isReg);
                      document.getElementById('authTabReg').classList.toggle('active', isReg);
                      document.getElementById('authSubmitBtn').textContent = isReg ? 'Create Organizer Account' : 'Sign In';
                      clearAlert('authAlert');
                    }

                    async function submitAuth() {
                      const body = new URLSearchParams({
                        username: document.getElementById('authUsername').value.trim(),
                        password: document.getElementById('authPassword').value
                      });
                      const endpoint = activeAuthMode === 'register' ? '/api/auth/register' : '/api/auth/login';
                      const res = await fetch(endpoint, { method: 'POST', body });
                      const data = await res.json();
                      if (!data.ok) {
                        setAlert('authAlert', false, data.message);
                        return;
                      }
                      document.getElementById('authPassword').value = '';
                      closeAuthModal();
                      await loadState();
                      showPage('create', document.getElementById('nav-create'));
                    }

                    async function logoutOrganizer() {
                      await fetch('/api/auth/logout', { method: 'POST' });
                      showPage('book', document.getElementById('nav-book'));
                      await loadState();
                    }

                    function setBookingMode(mode) {
                      const isSingle = mode === 'single';
                      document.getElementById('singleModeFields').style.display = isSingle ? 'block' : 'none';
                      document.getElementById('teamModeFields').style.display = isSingle ? 'none' : 'block';
                      document.getElementById('modeSingleBtn').classList.toggle('active', isSingle);
                      document.getElementById('modeTeamBtn').classList.toggle('active', !isSingle);
                    }

                    function validateField(el, errId, testFn, msg) {
                      const val = el.value.trim();
                      const errEl = errId ? document.getElementById(errId) : null;
                      if (!val) {
                        el.classList.remove('invalid');
                        if (errEl) errEl.textContent = '';
                        return false;
                      }
                      if (!testFn(val)) {
                        el.classList.add('invalid');
                        if (errEl) errEl.textContent = msg;
                        return false;
                      }
                      el.classList.remove('invalid');
                      if (errEl) errEl.textContent = '';
                      return true;
                    }

                    function validateNameInput(el, errId) {
                      return validateField(el, errId, v => NAME_PATTERN.test(v), 'Letters and spaces only (no numbers or symbols).');
                    }

                    function validateUsnInput(el, errId) {
                      return validateField(el, errId, v => USN_PATTERN.test(v), 'Use 4-20 alphanumeric characters.');
                    }

                    function validateCollegeInput(el, errId) {
                      return validateField(
                        el,
                        errId,
                        v => v.length >= 3 && v.length <= 80 && /[A-Za-z]/.test(v),
                        'Enter a valid college name (3-80 chars, must include letters).'
                      );
                    }

                    async function loadState() {
                      const res = await fetch('/api/state?eventId=' + encodeURIComponent(currentEventId || ''));
                      appState = await res.json();
                      const isOrg = Boolean(appState.organizer);

                      const dbBadge = document.getElementById('dbBadge');
                      if (dbBadge) {
                        dbBadge.textContent = appState.supabaseConnected ? 'DB: Supabase' : 'DB: Local File';
                        dbBadge.className = 'badge ' + (appState.supabaseConnected ? 'ok' : 'wait');
                        dbBadge.title = appState.storageMode || '';
                      }

                      document.getElementById('nav-create').style.display = isOrg ? 'inline-block' : 'none';
                      document.getElementById('nav-manage').style.display = isOrg ? 'inline-block' : 'none';
                      document.getElementById('exportCsvBtn').style.display = isOrg ? 'inline-block' : 'none';
                      document.getElementById('loginOpenBtn').style.display = isOrg ? 'none' : 'inline-block';
                      document.getElementById('logoutBtn').style.display = isOrg ? 'inline-block' : 'none';
                      const orgBadge = document.getElementById('orgBadge');
                      orgBadge.style.display = isOrg ? 'inline-block' : 'none';
                      if (isOrg) orgBadge.textContent = 'Organizer: ' + appState.organizer;

                      currentEventId = appState.selectedEventId || '';
                      document.getElementById('stEvents').textContent = appState.stats.totalEvents;
                      document.getElementById('stTotal').textContent = appState.stats.totalRegistered;
                      document.getElementById('stChecked').textContent = appState.stats.checkedIn;
                      document.getElementById('stRevenue').textContent = `Rs. ${appState.stats.revenue}`;

                      const hasEvents = appState.events && appState.events.length > 0;
                      document.getElementById('noEventsBanner').style.display = hasEvents ? 'none' : 'block';
                      document.getElementById('bookContent').style.display = hasEvents ? 'grid' : 'none';
                      document.getElementById('emptyActionBtn').textContent = isOrg ? 'Go to Event Creator' : 'Organizer Login';

                      renderEventCatalog();
                      renderCreatedEventsList();
                      renderSeatGrid(appState.seatGrid);
                      renderEventSelects();
                      updateSingleFeeBanner();
                      updateTeamSummary();
                      renderDirectory();
                    }

                    function getCurrentEventObj() {
                      if (!appState || !appState.events || appState.events.length === 0) return null;
                      return appState.events.find(e => e.id === currentEventId) || appState.events[0];
                    }

                    function renderCreatedEventsList() {
                      const listEl = document.getElementById('createdEventsList');
                      if (!appState.events || appState.events.length === 0) {
                        listEl.innerHTML = '<div style="color:var(--muted);font-size:0.88rem;">No events created yet. Use the form above to create your first event.</div>';
                        return;
                      }
                      listEl.innerHTML = appState.events.map(ev => `
                        <div class="event-card" style="cursor:default;">
                          <div class="event-top">
                            <span class="track-pill">${escapeHtml(ev.track)}</span>
                            <span style="font-size:0.77rem;color:var(--muted);font-weight:600;">${ev.freeSeats}/${ev.totalSeats} seats left</span>
                          </div>
                          <div class="event-title">${escapeHtml(ev.title)}</div>
                          <div class="event-criteria">${escapeHtml(ev.schedule)}<br/><strong>Criteria:</strong> ${escapeHtml(ev.criteria)}<br/><strong>Created by:</strong> ${escapeHtml(ev.createdBy)}</div>
                          <div class="event-fees">College: Rs. ${ev.collegeFee} &bull; External: Rs. ${ev.externalFee} &bull; Max team: ${ev.maxTeamSize}</div>
                          <div style="display:flex;gap:8px;margin-top:8px;align-items:center;">
                            <button type="button" class="btn-sm" onclick="switchEvent('${ev.id}'); showPage('book', document.getElementById('nav-book'));">Book &amp; Pay</button>
                            ${ev.isOwner
                              ? `<button type="button" class="btn-danger" onclick="deleteCreatedEvent('${ev.id}')">Delete</button>`
                              : `<span style="font-size:0.76rem;color:var(--muted);">Protected (owner only)</span>`}
                          </div>
                        </div>
                      `).join('');
                    }

                    async function deleteCreatedEvent(eventId) {
                      const res = await fetch('/api/delete-event', {
                        method: 'POST',
                        body: new URLSearchParams({ eventId })
                      });
                      const data = await res.json();
                      setAlert('createEventAlert', data.ok, data.message);
                      if (currentEventId === eventId) currentEventId = '';
                      await loadState();
                    }

                    function renderEventCatalog() {
                      const wrap = document.getElementById('eventCards');
                      wrap.innerHTML = appState.events.map(ev => `
                        <button type="button" class="event-card ${ev.id === currentEventId ? 'active' : ''}" onclick="switchEvent('${ev.id}')">
                          <div class="event-top">
                            <span class="track-pill">${escapeHtml(ev.track)}</span>
                            <span style="font-size:0.77rem;color:var(--muted);font-weight:600;">${ev.freeSeats}/${ev.totalSeats} seats left</span>
                          </div>
                          <div class="event-title">${escapeHtml(ev.title)}</div>
                          <div class="event-criteria">${escapeHtml(ev.criteria)}</div>
                          <div class="event-fees">College: Rs. ${ev.collegeFee} &bull; External: Rs. ${ev.externalFee}</div>
                        </button>
                      `).join('');

                      const cur = getCurrentEventObj();
                      if (cur) {
                        document.getElementById('selectedEventCriteria').innerHTML = `
                          <strong>${escapeHtml(cur.title)}</strong> (${escapeHtml(cur.schedule)})<br/>
                          <span style="color:var(--muted);"><strong>Eligibility Criteria:</strong> ${escapeHtml(cur.criteria)} &bull; Max team size: ${cur.maxTeamSize}</span>
                        `;
                      }
                    }

                    function renderEventSelects() {
                      const filterSel = document.getElementById('filterEvent');
                      const prevFilter = filterSel.value || 'ALL';
                      filterSel.innerHTML = `<option value="ALL">All Events</option>` + appState.events.map(ev =>
                        `<option value="${ev.id}">${escapeHtml(ev.title)}</option>`
                      ).join('');
                      filterSel.value = prevFilter;
                    }

                    function switchEvent(eventId) {
                      currentEventId = eventId;
                      selectedSeat = null;
                      updateSeatLabel();
                      document.getElementById('seatDetail').style.display = 'none';
                      loadState();
                    }

                    function updateSingleFeeBanner() {
                      const cur = getCurrentEventObj();
                      if (!cur) return;
                      const type = document.getElementById('singleType').value;
                      const fee = type === 'external' ? cur.externalFee : cur.collegeFee;
                      document.getElementById('singleFeeAmount').textContent = `Rs. ${fee}`;
                    }

                    function updateSeatLabel() {
                      const cur = getCurrentEventObj();
                      const prefix = cur ? cur.title : currentEventId;
                      document.getElementById('selectedSeatLabel').textContent = selectedSeat
                        ? `${prefix} — Row ${selectedSeat.row}, Seat ${selectedSeat.seat}`
                        : 'Auto-assign next available seat';
                    }

                    function clearSelectedSeat() {
                      selectedSeat = null;
                      updateSeatLabel();
                      if (appState) renderSeatGrid(appState.seatGrid);
                    }

                    function renderSeatGrid(gridMatrix) {
                      const container = document.getElementById('seatGrid');
                      container.innerHTML = '';
                      gridMatrix.forEach((rowArr, idx) => {
                        const rowDiv = document.createElement('div');
                        rowDiv.className = 'seat-row';
                        const lbl = document.createElement('div');
                        lbl.className = 'row-label';
                        lbl.textContent = `Row ${idx + 1}`;
                        rowDiv.appendChild(lbl);

                        rowArr.forEach(cell => {
                          const btn = document.createElement('button');
                          let cls = 'seat free';
                          if (cell.booked) cls = cell.checkedIn ? 'seat checked' : 'seat booked';
                          else if (selectedSeat && selectedSeat.row === cell.row && selectedSeat.seat === cell.seat) cls = 'seat selected';
                          btn.type = 'button';
                          btn.className = cls;
                          btn.textContent = `S${cell.seat}`;
                          btn.title = cell.booked
                            ? (cell.name ? `${cell.ticketId} | ${cell.name} (${cell.collegeName})` : `Row ${cell.row}, Seat ${cell.seat} (Booked)`)
                            : `Row ${cell.row}, Seat ${cell.seat}`;
                          btn.onclick = () => onSeatClick(cell);
                          rowDiv.appendChild(btn);
                        });
                        container.appendChild(rowDiv);
                      });
                    }

                    function onSeatClick(cell) {
                      const detail = document.getElementById('seatDetail');
                      if (!cell.booked) {
                        selectedSeat = { row: cell.row, seat: cell.seat };
                        updateSeatLabel();
                        renderSeatGrid(appState.seatGrid);
                        detail.style.display = 'none';
                        return;
                      }
                      detail.style.display = 'block';
                      if (!cell.ticketId) {
                        detail.innerHTML = `<div><strong>Row ${cell.row}, Seat ${cell.seat}</strong> is already booked. Please choose another green seat.</div>`;
                        return;
                      }
                      detail.innerHTML = `
                        <div><strong>Row ${cell.row}, Seat ${cell.seat}</strong> &mdash; <strong>${escapeHtml(cell.name)}</strong> (${escapeHtml(cell.usn)}) &bull; ${escapeHtml(cell.collegeName)}</div>
                        <div style="display:flex;gap:8px;flex-wrap:wrap;margin-top:8px;">
                          <button type="button" class="btn-sm" onclick="openTicketById('${escapeHtml(cell.ticketId)}')">View Pass</button>
                          <button type="button" class="btn-sm" onclick="toggleCheckIn('${escapeHtml(cell.ticketId)}')">${cell.checkedIn ? 'Undo Check-In' : 'Check In'}</button>
                          <button type="button" class="btn-danger" onclick="cancelTicket('${escapeHtml(cell.ticketId)}')">Release Seat</button>
                        </div>
                      `;
                    }

                    function setAlert(id, ok, msg) {
                      const el = document.getElementById(id);
                      el.style.display = '';
                      el.textContent = msg;
                      el.className = 'alert ' + (ok ? 'ok' : 'err');
                    }

                    function clearAlert(id) {
                      const el = document.getElementById(id);
                      el.style.display = '';
                      el.textContent = '';
                      el.className = 'alert';
                    }

                    function openSinglePayment() {
                      const cur = getCurrentEventObj();
                      if (!cur) {
                        setAlert('singleAlert', false, 'Create an event first before booking.');
                        return;
                      }
                      const nameEl = document.getElementById('singleName');
                      const usnEl = document.getElementById('singleUsn');
                      const colEl = document.getElementById('singleCollege');
                      const nOk = validateNameInput(nameEl, 'singleNameErr');
                      const uOk = validateUsnInput(usnEl, 'singleUsnErr');
                      const cOk = validateCollegeInput(colEl, 'singleCollegeErr');
                      if (!nOk || !uOk || !cOk) {
                        setAlert('singleAlert', false, 'Please enter a valid Name (letters only), USN, and College Name.');
                        return;
                      }
                      const type = document.getElementById('singleType').value;
                      const fee = type === 'external' ? cur.externalFee : cur.collegeFee;

                      pendingPaymentMode = 'single';
                      pendingPayload = {
                        name: nameEl.value.trim(),
                        usn: usnEl.value.trim(),
                        collegeName: colEl.value.trim(),
                        eventId: cur.id,
                        type: type,
                        row: selectedSeat ? selectedSeat.row : '',
                        seat: selectedSeat ? selectedSeat.seat : ''
                      };
                      openPayModal(`${cur.title} • ${nameEl.value.trim()} (${colEl.value.trim()})`, fee);
                    }

                    function openPayModal(summaryText, amount) {
                      document.getElementById('paySummary').textContent = summaryText;
                      document.getElementById('payConfirmBtn').textContent = `Pay Rs. ${amount} & Complete Registration`;
                      clearAlert('payAlert');
                      document.getElementById('payModal').style.display = 'flex';
                    }

                    function closePayModal() {
                      document.getElementById('payModal').style.display = 'none';
                    }

                    function setPayMethod(method, btn) {
                      activePayMethod = method;
                      document.querySelectorAll('#payModal .pay-tab').forEach(b => b.classList.remove('active'));
                      if (btn) btn.classList.add('active');
                      document.getElementById('pay-UPI').style.display = method === 'UPI' ? 'block' : 'none';
                      document.getElementById('pay-CARD').style.display = method === 'CARD' ? 'block' : 'none';
                      document.getElementById('pay-NETBANKING').style.display = method === 'NETBANKING' ? 'block' : 'none';
                    }

                    function appendUpi(suffix) {
                      const el = document.getElementById('upiId');
                      const base = el.value.split('@')[0].trim() || 'student';
                      el.value = base + suffix;
                    }

                    async function confirmPayment() {
                      let paymentRef = '';
                      if (activePayMethod === 'UPI') {
                        paymentRef = document.getElementById('upiId').value.trim();
                      } else if (activePayMethod === 'CARD') {
                        const card = document.getElementById('cardNum').value.trim();
                        const exp = document.getElementById('cardExp').value.trim();
                        const cvv = document.getElementById('cardCvv').value.trim();
                        const expParts = exp.split('/');
                        if (expParts.length !== 2 || !/^\\d{2}$/.test(expParts[0]) || !/^\\d{2}$/.test(expParts[1]) || Number(expParts[0]) < 1 || Number(expParts[0]) > 12) {
                          setAlert('payAlert', false, 'Enter card expiry in MM/YY format.');
                          return;
                        }
                        if (!/^\\d{3}$/.test(cvv)) {
                          setAlert('payAlert', false, 'Enter a valid 3-digit CVV.');
                          return;
                        }
                        paymentRef = card;
                      } else {
                        paymentRef = document.getElementById('bankName').value;
                      }

                      const body = new URLSearchParams(pendingPayload);
                      body.set('paymentMethod', activePayMethod);
                      body.set('paymentRef', paymentRef);

                      const endpoint = pendingPaymentMode === 'team' ? '/api/book-team' : '/api/book-participant';
                      const res = await fetch(endpoint, { method: 'POST', body });
                      const data = await res.json();

                      if (!data.ok) {
                        setAlert('payAlert', false, data.message);
                        return;
                      }

                      closePayModal();
                      if (pendingPaymentMode === 'single') {
                        setAlert('singleAlert', true, data.message);
                        selectedSeat = null;
                        updateSeatLabel();
                        document.getElementById('singleName').value = '';
                        document.getElementById('singleUsn').value = '';
                        await loadState();
                        if (data.record) showTicket(data.record);
                      } else {
                        setAlert('teamAlert', true, data.message);
                        await loadState();
                        if (data.records && data.records.length > 0) showTicket(data.records[0]);
                      }
                    }

                    let memberCounter = 0;
                    function addTeamMemberRow() {
                      memberCounter++;
                      const id = memberCounter;
                      const container = document.getElementById('teamMembersContainer');
                      const div = document.createElement('div');
                      div.className = 'member-row';
                      div.id = 'member-' + id;
                      div.innerHTML = `
                        <div>
                          <input class="tm-name" placeholder="Member Full Name (letters only)" oninput="validateNameInput(this, 'tm-nerr-${id}')" />
                          <div id="tm-nerr-${id}" class="field-err"></div>
                        </div>
                        <div>
                          <input class="tm-usn" placeholder="Member USN (e.g. 4MW24CS045)" oninput="validateUsnInput(this, 'tm-uerr-${id}')" />
                          <div id="tm-uerr-${id}" class="field-err"></div>
                        </div>
                        <button type="button" class="btn-danger" onclick="removeTeamMemberRow(${id})">Remove</button>
                      `;
                      container.appendChild(div);
                      updateTeamSummary();
                    }

                    function removeTeamMemberRow(id) {
                      const container = document.getElementById('teamMembersContainer');
                      if (container.children.length <= 1) return;
                      const row = document.getElementById('member-' + id);
                      if (row) row.remove();
                      updateTeamSummary();
                    }

                    function updateTeamSummary() {
                      const ev = getCurrentEventObj();
                      if (!ev) return;
                      const count = document.getElementById('teamMembersContainer').children.length;
                      const type = document.getElementById('teamType').value;
                      const unit = type === 'external' ? ev.externalFee : ev.collegeFee;
                      document.getElementById('teamFeeBreakdown').textContent = `${count} members × Rs. ${unit}`;
                      document.getElementById('teamFeeAmount').textContent = `Rs. ${count * unit}`;
                    }

                    function openTeamPayment() {
                      const ev = getCurrentEventObj();
                      if (!ev) {
                        setAlert('teamAlert', false, 'Create an event first before booking a team.');
                        return;
                      }
                      const colEl = document.getElementById('teamCollege');
                      const colOk = validateCollegeInput(colEl, 'teamCollegeErr');
                      const rows = document.querySelectorAll('#teamMembersContainer .member-row');
                      const lines = [];
                      let allValid = colOk;
                      rows.forEach(r => {
                        const nameEl = r.querySelector('.tm-name');
                        const usnEl = r.querySelector('.tm-usn');
                        const nOk = validateNameInput(nameEl, nameEl.nextElementSibling.id);
                        const uOk = validateUsnInput(usnEl, usnEl.nextElementSibling.id);
                        if (!nOk || !uOk) allValid = false;
                        lines.push(`${usnEl.value.trim()}|${nameEl.value.trim()}`);
                      });
                      if (!allValid || lines.length === 0) {
                        setAlert('teamAlert', false, 'Fix College Name and member Name/USN fields before payment.');
                        return;
                      }
                      if (lines.length > ev.maxTeamSize) {
                        setAlert('teamAlert', false, `${ev.title} allows at most ${ev.maxTeamSize} team members.`);
                        return;
                      }
                      const type = document.getElementById('teamType').value;
                      const total = lines.length * (type === 'external' ? ev.externalFee : ev.collegeFee);

                      pendingPaymentMode = 'team';
                      pendingPayload = {
                        eventId: ev.id,
                        collegeName: colEl.value.trim(),
                        type: type,
                        membersData: lines.join('\\n')
                      };
                      openPayModal(`${ev.title} • Team (${lines.length} members) • ${colEl.value.trim()}`, total);
                    }

                    async function createNewEvent() {
                      const body = new URLSearchParams({
                        title: document.getElementById('newTitle').value.trim(),
                        track: document.getElementById('newTrack').value,
                        schedule: document.getElementById('newSchedule').value.trim(),
                        collegeFee: document.getElementById('newCollegeFee').value,
                        externalFee: document.getElementById('newExternalFee').value,
                        maxTeamSize: document.getElementById('newMaxTeam').value,
                        criteria: document.getElementById('newCriteria').value.trim()
                      });
                      const res = await fetch('/api/create-event', { method: 'POST', body });
                      const data = await res.json();
                      setAlert('createEventAlert', data.ok, data.message);
                      if (data.ok) {
                        currentEventId = data.eventId;
                        document.getElementById('newTitle').value = '';
                        document.getElementById('newSchedule').value = '';
                        document.getElementById('newCriteria').value = '';
                        await loadState();
                      }
                    }

                    async function toggleCheckIn(ticketId) {
                      await fetch('/api/checkin', { method: 'POST', body: new URLSearchParams({ ticketId }) });
                      document.getElementById('seatDetail').style.display = 'none';
                      await loadState();
                    }

                    async function cancelTicket(ticketId) {
                      await fetch('/api/cancel', { method: 'POST', body: new URLSearchParams({ ticketId }) });
                      document.getElementById('seatDetail').style.display = 'none';
                      await loadState();
                    }

                    async function resetCurrentEvent() {
                      if (!currentEventId) return;
                      await fetch('/api/reset-event', { method: 'POST', body: new URLSearchParams({ eventId: currentEventId }) });
                      selectedSeat = null;
                      updateSeatLabel();
                      document.getElementById('seatDetail').style.display = 'none';
                      await loadState();
                    }

                    function renderDirectory() {
                      if (!appState) return;
                      const q = document.getElementById('searchBox').value.trim().toLowerCase();
                      const evFilter = document.getElementById('filterEvent').value;
                      const tbody = document.getElementById('dirBody');
                      const filtered = appState.bookings.filter(b => {
                        if (evFilter !== 'ALL' && b.eventId !== evFilter) return false;
                        if (!q) return true;
                        return b.ticketId.toLowerCase().includes(q)
                          || b.transactionId.toLowerCase().includes(q)
                          || b.usn.toLowerCase().includes(q)
                          || b.name.toLowerCase().includes(q)
                          || b.collegeName.toLowerCase().includes(q);
                      });
                      if (filtered.length === 0) {
                        tbody.innerHTML = '<tr><td colspan="6" style="color:var(--muted);text-align:center;padding:24px;">No registrations yet.</td></tr>';
                        return;
                      }
                      tbody.innerHTML = filtered.map(b => `
                        <tr>
                          <td><strong>${escapeHtml(b.ticketId)}</strong><br/><span style="color:var(--muted);font-size:0.78rem;">${escapeHtml(b.transactionId)}</span></td>
                          <td><strong>${escapeHtml(b.name)}</strong> (${escapeHtml(b.usn)})<br/><span style="color:var(--muted);font-size:0.8rem;">${escapeHtml(b.collegeName)}</span></td>
                          <td>${escapeHtml(b.eventTitle)}<br/><span style="color:var(--muted);font-size:0.8rem;">Row ${b.row}, Seat ${b.seat}</span></td>
                          <td><strong>Rs. ${b.amountPaid}</strong> (${escapeHtml(b.paymentMethod)})<br/><span style="color:var(--muted);font-size:0.78rem;">${escapeHtml(b.paymentRef)}</span></td>
                          <td><span class="badge ${b.checkedIn ? 'ok' : 'wait'}">${b.checkedIn ? 'Checked In' : 'Paid'}</span></td>
                          <td>
                            <div style="display:flex;gap:6px;flex-wrap:wrap;">
                              <button class="btn-sm" onclick="toggleCheckIn('${escapeHtml(b.ticketId)}')">${b.checkedIn ? 'Undo' : 'Check In'}</button>
                              <button class="btn-sm" onclick="openTicketById('${escapeHtml(b.ticketId)}')">Pass</button>
                              <button class="btn-danger" onclick="cancelTicket('${escapeHtml(b.ticketId)}')">Cancel</button>
                            </div>
                          </td>
                        </tr>
                      `).join('');
                    }

                    function openTicketById(ticketId) {
                      if (!appState) return;
                      const rec = appState.bookings.find(b => b.ticketId === ticketId);
                      if (rec) showTicket(rec);
                    }

                    function showTicket(rec) {
                      document.getElementById('ticketBody').innerHTML = `
                        <div class="ticket-row"><span>Ticket ID</span><strong>${escapeHtml(rec.ticketId)}</strong></div>
                        <div class="ticket-row"><span>Transaction ID</span><strong>${escapeHtml(rec.transactionId)}</strong></div>
                        <div class="ticket-row"><span>Participant</span><strong>${escapeHtml(rec.name)}</strong></div>
                        <div class="ticket-row"><span>USN</span><strong>${escapeHtml(rec.usn)}</strong></div>
                        <div class="ticket-row"><span>College</span><strong>${escapeHtml(rec.collegeName)}</strong></div>
                        <div class="ticket-row"><span>Event</span><strong>${escapeHtml(rec.eventTitle)}</strong></div>
                        <div class="ticket-row"><span>Seat</span><strong>Row ${rec.row}, Seat ${rec.seat}</strong></div>
                        <div class="ticket-row"><span>Category</span><strong>${escapeHtml(rec.participantType)}</strong></div>
                        <div class="ticket-row"><span>Paid Amount</span><strong>Rs. ${rec.amountPaid} (${escapeHtml(rec.paymentMethod)})</strong></div>
                        <div class="ticket-row"><span>Payment Ref</span><span>${escapeHtml(rec.paymentRef)}</span></div>
                        <div class="ticket-row"><span>Booked At</span><span>${escapeHtml(rec.registeredAt)}</span></div>
                      `;
                      document.getElementById('ticketModal').style.display = 'flex';
                    }

                    function closeTicket() {
                      document.getElementById('ticketModal').style.display = 'none';
                    }

                    function escapeHtml(str) {
                      return String(str).replace(/[&<>"']/g, ch => ({
                        '&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'
                      }[ch]));
                    }

                    addTeamMemberRow();
                    addTeamMemberRow();
                    loadState();
                  </script>
                </body>
                </html>
                """;
    }
}
