package com.fest.booking;

import com.fest.events.EventTrack;
import com.fest.exception.DuplicateUSNException;
import com.fest.exception.SeatTakenException;
import com.fest.participant.CollegeStudent;
import com.fest.participant.ExternalStudent;
import com.fest.participant.FestParticipant;
import com.fest.participant.ParticipantInput;
import com.fest.participant.ParticipantValidator;
import com.fest.participant.Registerable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Thread-safe persistent store for Tech-Fest events/hackathons, registrations,
 * mandatory college info, online payment transactions, seats, and check-ins.
 */
public class FestDataStore {

    public static final int ROWS = 4;
    public static final int COLS = 6;
    private static final DateTimeFormatter TS_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public static class FestEvent {
        public final String id;
        public final String title;
        public final EventTrack track;
        public final String criteria;
        public final String schedule;
        public final int collegeFee;
        public final int externalFee;
        public final int maxTeamSize;
        public final String createdBy;

        public FestEvent(
                String id,
                String title,
                EventTrack track,
                String criteria,
                String schedule,
                int collegeFee,
                int externalFee,
                int maxTeamSize,
                String createdBy) {
            this.id = id;
            this.title = title;
            this.track = track;
            this.criteria = criteria;
            this.schedule = schedule;
            this.collegeFee = collegeFee;
            this.externalFee = externalFee;
            this.maxTeamSize = maxTeamSize;
            this.createdBy = createdBy == null || createdBy.trim().isEmpty() ? "organizer" : createdBy.trim();
        }
    }

    public static class BookingRecord {
        public final String ticketId;
        public final String transactionId;
        public final String usn;
        public final String name;
        public final String collegeName;
        public final String eventId;
        public final String eventTitle;
        public final EventTrack track;
        public final String participantType;
        public final int amountPaid;
        public final String paymentMethod;
        public final String paymentRef;
        public final int row;
        public final int seat;
        public boolean checkedIn;
        public final String registeredAt;

        public BookingRecord(
                String ticketId,
                String transactionId,
                String usn,
                String name,
                String collegeName,
                String eventId,
                String eventTitle,
                EventTrack track,
                String participantType,
                int amountPaid,
                String paymentMethod,
                String paymentRef,
                int row,
                int seat,
                boolean checkedIn,
                String registeredAt) {
            this.ticketId = ticketId;
            this.transactionId = transactionId;
            this.usn = usn;
            this.name = name;
            this.collegeName = collegeName;
            this.eventId = eventId;
            this.eventTitle = eventTitle;
            this.track = track;
            this.participantType = participantType;
            this.amountPaid = amountPaid;
            this.paymentMethod = paymentMethod;
            this.paymentRef = paymentRef;
            this.row = row;
            this.seat = seat;
            this.checkedIn = checkedIn;
            this.registeredAt = registeredAt;
        }
    }

    private final Path bookingsPath;
    private final Path eventsPath;
    private final Path organizersPath;
    private final SupabaseClient supabase;
    private final SecureRandom secureRandom = new SecureRandom();
    private boolean supabaseConnected = false;
    private String storageMode = "Local Storage";
    private final Map<String, String> organizerHashes = new LinkedHashMap<>();
    private final Map<String, String> activeSessions = new HashMap<>();
    private final Map<String, FestEvent> events = new LinkedHashMap<>();
    private final Map<String, SeatBooking> eventSeats = new LinkedHashMap<>();
    private final Set<String> registeredUSNs = new HashSet<>();
    private final List<BookingRecord> records = new ArrayList<>();
    private int nextTicketNumber = 1001;
    private int nextEventNumber = 1;

    public FestDataStore(Path bookingsPath) {
        this(bookingsPath, SupabaseClient.fromEnvironment(Path.of(".env")));
    }

    public FestDataStore(Path bookingsPath, SupabaseClient supabase) {
        this.bookingsPath = bookingsPath;
        Path parent = bookingsPath.getParent();
        this.eventsPath = parent != null ? parent.resolve("events.tsv") : Path.of("events.tsv");
        this.organizersPath = parent != null ? parent.resolve("organizers.tsv") : Path.of("organizers.tsv");
        this.supabase = supabase;

        if (this.supabase != null) {
            try {
                loadFromSupabase();
                this.supabaseConnected = true;
                this.storageMode = "Supabase PostgreSQL Connected";
                return;
            } catch (Exception e) {
                System.err.println("Supabase connection failed, falling back to local files: " + e.getMessage());
                this.supabaseConnected = false;
                this.storageMode = "Local Fallback (Supabase Error: " + e.getMessage() + ")";
            }
        } else {
            this.storageMode = "Local Storage (Add .env for Supabase)";
        }
        loadOrganizersFromDisk();
        loadEventsFromDisk();
        loadBookingsFromDisk();
    }

    private void loadFromSupabase() throws IOException, InterruptedException {
        organizerHashes.putAll(supabase.fetchOrganizers());
        List<FestEvent> remoteEvents = supabase.fetchEvents();
        for (FestEvent ev : remoteEvents) {
            events.put(ev.id, ev);
            eventSeats.put(ev.id, new SeatBooking(ROWS, COLS));
            updateNextEventNum(ev.id);
        }
        List<BookingRecord> remoteBookings = supabase.fetchBookings();
        for (BookingRecord rec : remoteBookings) {
            SeatBooking venue = eventSeats.get(rec.eventId);
            if (venue != null && !venue.isBooked(rec.row, rec.seat)) {
                try {
                    venue.bookSeatOrThrow(rec.row, rec.seat);
                    registeredUSNs.add(rec.usn.toUpperCase());
                    records.add(rec);
                    updateNextTicketNum(rec.ticketId);
                } catch (SeatTakenException ignored) {
                }
            }
        }
        if (organizerHashes.isEmpty() && events.isEmpty() && records.isEmpty()) {
            loadOrganizersFromDisk();
            loadEventsFromDisk();
            loadBookingsFromDisk();
            for (Map.Entry<String, String> entry : organizerHashes.entrySet()) {
                supabase.insertOrganizer(entry.getKey(), entry.getValue());
            }
            for (FestEvent ev : events.values()) {
                supabase.insertEvent(ev);
            }
            if (!records.isEmpty()) {
                supabase.insertBookings(records);
            }
        }
        saveOrganizersToDisk();
        saveEventsToDisk();
        saveBookingsToDisk();
    }

    public synchronized String registerOrganizer(String rawUsername, String rawPassword) {
        String username = rawUsername == null ? "" : rawUsername.trim().toLowerCase();
        String password = rawPassword == null ? "" : rawPassword;

        if (!username.matches("^[a-z0-9_]{3,24}$")) {
            throw new IllegalArgumentException("Username must be 3-24 lowercase letters, digits, or underscores.");
        }
        if (password.length() < 6) {
            throw new IllegalArgumentException("Password must be at least 6 characters.");
        }
        if (organizerHashes.containsKey(username)) {
            throw new IllegalArgumentException("Organizer username is already registered. Please sign in.");
        }

        String hash = hashPassword(password);
        if (supabaseConnected) {
            try {
                supabase.insertOrganizer(username, hash);
            } catch (Exception e) {
                throw new IllegalStateException("Supabase organizer registration failed: " + e.getMessage(), e);
            }
        }
        organizerHashes.put(username, hash);
        saveOrganizersToDisk();
        return createSession(username);
    }

    public synchronized String loginOrganizer(String rawUsername, String rawPassword) {
        String username = rawUsername == null ? "" : rawUsername.trim().toLowerCase();
        String password = rawPassword == null ? "" : rawPassword;
        String storedHash = organizerHashes.get(username);
        if (storedHash == null || !verifyPassword(password, storedHash)) {
            throw new SecurityException("Invalid organizer username or password.");
        }
        return createSession(username);
    }

    public synchronized void logoutSession(String token) {
        if (token != null) {
            activeSessions.remove(token);
        }
    }

    public synchronized String getOrganizerForSession(String token) {
        if (token == null || token.isEmpty()) return null;
        return activeSessions.get(token);
    }

    private String createSession(String username) {
        byte[] bytes = new byte[24];
        secureRandom.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        activeSessions.put(token, username);
        return token;
    }

    private String hashPassword(String password) {
        byte[] salt = new byte[16];
        secureRandom.nextBytes(salt);
        String saltB64 = Base64.getEncoder().encodeToString(salt);
        return saltB64 + ":" + sha256Hex(saltB64 + ":" + password);
    }

    private boolean verifyPassword(String password, String stored) {
        String[] parts = stored.split(":", 2);
        if (parts.length != 2) return false;
        String computed = sha256Hex(parts[0] + ":" + password);
        return MessageDigest.isEqual(
                computed.getBytes(StandardCharsets.UTF_8),
                parts[1].getBytes(StandardCharsets.UTF_8));
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private void updateNextTicketNum(String ticketId) {
        if (ticketId != null && ticketId.startsWith("TF-")) {
            try {
                int num = Integer.parseInt(ticketId.substring(3));
                if (num >= nextTicketNumber) nextTicketNumber = num + 1;
            } catch (NumberFormatException ignored) {
            }
        }
    }

    public synchronized FestEvent createEvent(
            String title,
            EventTrack track,
            String criteria,
            String schedule,
            int collegeFee,
            int externalFee,
            int maxTeamSize,
            String creatorUsername) {

        if (creatorUsername == null || creatorUsername.trim().isEmpty()) {
            throw new SecurityException("Organizer sign-in required to create events.");
        }
        if (title == null || title.trim().length() < 3) {
            throw new IllegalArgumentException("Event/Hackathon name must be at least 3 characters.");
        }
        if (track == null) {
            throw new IllegalArgumentException("Please select an event category.");
        }
        if (criteria == null || criteria.trim().length() < 5) {
            throw new IllegalArgumentException("Please enter eligibility criteria/rules for this event.");
        }
        if (collegeFee < 0 || externalFee < 0) {
            throw new IllegalArgumentException("Registration fees cannot be negative.");
        }
        if (maxTeamSize < 1 || maxTeamSize > 10) {
            throw new IllegalArgumentException("Max team size must be between 1 and 10.");
        }

        String id = "EVT-" + (nextEventNumber++);
        String cleanSchedule = (schedule == null || schedule.trim().isEmpty())
                ? "Main Campus • Schedule TBA"
                : schedule.trim();
        FestEvent ev = new FestEvent(
                id,
                title.trim(),
                track,
                criteria.trim(),
                cleanSchedule,
                collegeFee,
                externalFee,
                maxTeamSize,
                creatorUsername.trim().toLowerCase()
        );
        if (supabaseConnected) {
            try {
                supabase.insertEvent(ev);
            } catch (Exception e) {
                throw new IllegalStateException("Supabase save failed: " + e.getMessage(), e);
            }
        }
        events.put(id, ev);
        eventSeats.put(id, new SeatBooking(ROWS, COLS));
        saveEventsToDisk();
        return ev;
    }

    public synchronized FestEvent getEventOrDefault(String eventId) {
        if (events.isEmpty()) {
            return null;
        }
        if (eventId != null && events.containsKey(eventId)) {
            return events.get(eventId);
        }
        return events.values().iterator().next();
    }

    public synchronized void deleteEvent(String eventId, String actorUsername) {
        FestEvent ev = events.get(eventId);
        if (ev == null) {
            throw new IllegalArgumentException("Event not found: " + eventId);
        }
        requireEventOwner(ev, actorUsername, "delete");
        if (supabaseConnected) {
            try {
                supabase.deleteEvent(eventId);
            } catch (Exception e) {
                throw new IllegalStateException("Supabase delete failed: " + e.getMessage(), e);
            }
        }
        events.remove(eventId);
        eventSeats.remove(eventId);
        Iterator<BookingRecord> it = records.iterator();
        while (it.hasNext()) {
            BookingRecord rec = it.next();
            if (rec.eventId.equals(eventId)) {
                registeredUSNs.remove(rec.usn);
                it.remove();
            }
        }
        saveEventsToDisk();
        saveBookingsToDisk();
    }

    private void requireEventOwner(FestEvent ev, String actorUsername, String action) {
        if (actorUsername == null || actorUsername.trim().isEmpty()) {
            throw new SecurityException("Organizer sign-in required to " + action + " this event.");
        }
        if (!ev.createdBy.equalsIgnoreCase(actorUsername.trim())) {
            throw new SecurityException(
                    "Access denied: only the event creator (" + ev.createdBy + ") can " + action + " \"" + ev.title + "\".");
        }
    }

    public synchronized BookingRecord registerAndBook(
            String rawUsn,
            String rawName,
            String rawCollegeName,
            String eventId,
            String type,
            String paymentMethod,
            String paymentRef,
            Integer requestedRow,
            Integer requestedSeat) throws DuplicateUSNException, SeatTakenException {

        FestEvent ev = events.get(eventId);
        if (ev == null) {
            throw new IllegalArgumentException("Selected event does not exist! Choose an active event first.");
        }

        String usn = rawUsn == null ? "" : rawUsn.trim().toUpperCase();
        String name = rawName == null ? "" : rawName.trim();
        String collegeName = rawCollegeName == null ? "" : rawCollegeName.trim();

        ParticipantValidator.validate(usn, name, ev.track, registeredUSNs);
        ParticipantValidator.validateCollegeName(collegeName);
        ParticipantValidator.validatePayment(paymentMethod, paymentRef);

        SeatBooking venue = eventSeats.get(ev.id);
        int targetRow;
        int targetSeat;

        if (requestedRow != null && requestedSeat != null) {
            targetRow = requestedRow;
            targetSeat = requestedSeat;
            venue.bookSeatOrThrow(targetRow, targetSeat);
        } else {
            int[] free = findNextFreeSeat(venue);
            if (free == null) {
                throw new SeatTakenException("All seats are booked for " + ev.title + "!");
            }
            targetRow = free[0];
            targetSeat = free[1];
            venue.bookSeatOrThrow(targetRow, targetSeat);
        }

        registeredUSNs.add(usn);

        boolean isExternal = "external".equalsIgnoreCase(type);
        FestParticipant participant = isExternal
                ? new ExternalStudent(name, usn)
                : new CollegeStudent(name, usn);

        if (participant instanceof Registerable) {
            ((Registerable) participant).register();
        }

        int fee = isExternal ? ev.externalFee : ev.collegeFee;
        String typeLabel = isExternal ? "External Student" : "College Student";
        String ticketId = "TF-" + (nextTicketNumber++);
        String txnId = generateTransactionId();
        String maskedRef = maskPaymentRef(paymentMethod, paymentRef);
        String now = LocalDateTime.now().format(TS_FORMAT);

        BookingRecord record = new BookingRecord(
                ticketId,
                txnId,
                usn,
                name,
                collegeName,
                ev.id,
                ev.title,
                ev.track,
                typeLabel,
                fee,
                paymentMethod.trim().toUpperCase(),
                maskedRef,
                targetRow,
                targetSeat,
                false,
                now
        );
        if (supabaseConnected) {
            try {
                supabase.insertBookings(List.of(record));
            } catch (Exception e) {
                venue.releaseSeat(targetRow, targetSeat);
                registeredUSNs.remove(usn);
                throw new IllegalStateException("Supabase booking failed: " + e.getMessage(), e);
            }
        }
        records.add(record);
        saveBookingsToDisk();
        return record;
    }

    /**
     * Atomically validates team members, payment, and seat capacity for a chosen event.
     */
    public synchronized List<BookingRecord> registerTeam(
            List<String[]> members,
            String rawCollegeName,
            String eventId,
            String type,
            String paymentMethod,
            String paymentRef) throws DuplicateUSNException, SeatTakenException {

        FestEvent ev = events.get(eventId);
        if (ev == null) {
            throw new IllegalArgumentException("Selected event does not exist!");
        }
        if (members == null || members.isEmpty()) {
            throw new IllegalArgumentException("Please add at least one team member!");
        }
        if (members.size() > ev.maxTeamSize) {
            throw new IllegalArgumentException(
                    ev.title + " allows a maximum team size of " + ev.maxTeamSize + " members.");
        }

        String collegeName = rawCollegeName == null ? "" : rawCollegeName.trim();
        ParticipantValidator.validateCollegeName(collegeName);
        ParticipantValidator.validatePayment(paymentMethod, paymentRef);

        Set<String> batchUsns = new HashSet<>();
        for (String[] m : members) {
            String usn = m[0] == null ? "" : m[0].trim().toUpperCase();
            String name = m[1] == null ? "" : m[1].trim();
            ParticipantValidator.validate(usn, name, ev.track, registeredUSNs);
            if (!batchUsns.add(usn)) {
                throw new DuplicateUSNException("Duplicate USN inside team: " + usn);
            }
        }

        SeatBooking venue = eventSeats.get(ev.id);
        int freeSeats = venue.getTotalSeats() - venue.getBookedCount();
        if (freeSeats < members.size()) {
            throw new SeatTakenException(
                    "Not enough free seats in " + ev.title + " (needed "
                            + members.size() + ", available " + freeSeats + ").");
        }

        String sharedTxn = generateTransactionId();
        String maskedRef = maskPaymentRef(paymentMethod, paymentRef);
        boolean isExternal = "external".equalsIgnoreCase(type);
        int perMemberFee = isExternal ? ev.externalFee : ev.collegeFee;
        String typeLabel = isExternal ? "External Student" : "College Student";
        String now = LocalDateTime.now().format(TS_FORMAT);

        List<BookingRecord> created = new ArrayList<>();
        for (String[] m : members) {
            String usn = m[0].trim().toUpperCase();
            String name = m[1].trim();
            int[] free = findNextFreeSeat(venue);
            venue.bookSeatOrThrow(free[0], free[1]);
            registeredUSNs.add(usn);

            FestParticipant participant = isExternal
                    ? new ExternalStudent(name, usn)
                    : new CollegeStudent(name, usn);
            if (participant instanceof Registerable) {
                ((Registerable) participant).register();
            }

            BookingRecord rec = new BookingRecord(
                    "TF-" + (nextTicketNumber++),
                    sharedTxn,
                    usn,
                    name,
                    collegeName,
                    ev.id,
                    ev.title,
                    ev.track,
                    typeLabel,
                    perMemberFee,
                    paymentMethod.trim().toUpperCase(),
                    maskedRef,
                    free[0],
                    free[1],
                    false,
                    now
            );
            created.add(rec);
        }
        if (supabaseConnected) {
            try {
                supabase.insertBookings(created);
            } catch (Exception e) {
                for (BookingRecord rec : created) {
                    venue.releaseSeat(rec.row, rec.seat);
                    registeredUSNs.remove(rec.usn);
                }
                throw new IllegalStateException("Supabase team booking failed: " + e.getMessage(), e);
            }
        }
        records.addAll(created);
        saveBookingsToDisk();
        return created;
    }

    public synchronized List<String> bulkImport(
            String batchText,
            String eventId,
            String defaultCollege,
            String defaultType,
            String paymentMethod,
            String paymentRef) {

        List<String> results = new ArrayList<>();
        if (batchText == null || batchText.trim().isEmpty()) {
            results.add("ERROR: Batch input is empty.");
            return results;
        }
        FestEvent targetEvent = events.get(eventId);
        if (targetEvent == null) {
            results.add("ERROR: Select a valid event before importing.");
            return results;
        }

        String[] lines = batchText.split("\\R");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) continue;
            try {
                ParticipantInput parsed = ParticipantInput.parse(line);
                BookingRecord rec = registerAndBook(
                        parsed.getUsn(),
                        parsed.getName(),
                        defaultCollege,
                        targetEvent.id,
                        defaultType,
                        paymentMethod,
                        paymentRef,
                        null,
                        null
                );
                results.add("OK [" + rec.ticketId + "] " + rec.usn + " (" + rec.name + ") -> "
                        + rec.eventTitle + " R" + rec.row + "-S" + rec.seat + " [PAID Rs." + rec.amountPaid + "]");
            } catch (DuplicateUSNException e) {
                results.add("SKIP [DuplicateUSNException] Line " + (i + 1) + ": " + e.getMessage() + " (" + line + ")");
            } catch (SeatTakenException e) {
                results.add("SKIP [SeatTakenException] Line " + (i + 1) + ": " + e.getMessage());
            } catch (IllegalArgumentException e) {
                results.add("ERR Line " + (i + 1) + ": " + e.getMessage() + " (" + line + ")");
            }
        }
        return results;
    }

    public synchronized BookingRecord toggleCheckIn(String ticketId, String actorUsername) {
        BookingRecord rec = findByTicketId(ticketId);
        if (rec == null) {
            throw new IllegalArgumentException("Ticket not found: " + ticketId);
        }
        FestEvent ev = events.get(rec.eventId);
        if (ev != null) {
            requireEventOwner(ev, actorUsername, "check in participants for");
        }
        boolean nextState = !rec.checkedIn;
        if (supabaseConnected) {
            try {
                supabase.updateCheckIn(rec.ticketId, nextState);
            } catch (Exception e) {
                throw new IllegalStateException("Supabase check-in update failed: " + e.getMessage(), e);
            }
        }
        rec.checkedIn = nextState;
        saveBookingsToDisk();
        return rec;
    }

    public synchronized BookingRecord cancelBooking(String ticketId, String actorUsername) {
        Iterator<BookingRecord> it = records.iterator();
        while (it.hasNext()) {
            BookingRecord rec = it.next();
            if (rec.ticketId.equalsIgnoreCase(ticketId)) {
                FestEvent ev = events.get(rec.eventId);
                if (ev != null) {
                    requireEventOwner(ev, actorUsername, "cancel bookings for");
                }
                if (supabaseConnected) {
                    try {
                        supabase.deleteBooking(rec.ticketId);
                    } catch (Exception e) {
                        throw new IllegalStateException("Supabase cancel failed: " + e.getMessage(), e);
                    }
                }
                SeatBooking venue = eventSeats.get(rec.eventId);
                if (venue != null) {
                    venue.releaseSeat(rec.row, rec.seat);
                }
                registeredUSNs.remove(rec.usn);
                it.remove();
                saveBookingsToDisk();
                return rec;
            }
        }
        throw new IllegalArgumentException("Ticket not found: " + ticketId);
    }

    public synchronized void resetEvent(String eventId, String actorUsername) {
        FestEvent ev = events.get(eventId);
        if (ev == null) {
            throw new IllegalArgumentException("Event not found: " + eventId);
        }
        requireEventOwner(ev, actorUsername, "clear bookings for");
        if (supabaseConnected) {
            try {
                supabase.deleteBookingsByEvent(ev.id);
            } catch (Exception e) {
                throw new IllegalStateException("Supabase reset failed: " + e.getMessage(), e);
            }
        }
        Iterator<BookingRecord> it = records.iterator();
        while (it.hasNext()) {
            BookingRecord rec = it.next();
            if (rec.eventId.equals(ev.id)) {
                registeredUSNs.remove(rec.usn);
                it.remove();
            }
        }
        eventSeats.put(ev.id, new SeatBooking(ROWS, COLS));
        saveBookingsToDisk();
    }

    public synchronized String exportCsv(String actorUsername) {
        if (actorUsername == null || actorUsername.trim().isEmpty()) {
            throw new SecurityException("Organizer sign-in required to export registrations.");
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Ticket ID,Transaction ID,USN,Name,College Name,Event ID,Event Name,Category,Participant Type,Amount Paid (INR),Payment Method,Seat,Checked In,Registered At\n");
        for (BookingRecord rec : records) {
            FestEvent ev = events.get(rec.eventId);
            if (ev == null || !ev.createdBy.equalsIgnoreCase(actorUsername.trim())) {
                continue;
            }
            sb.append(csvCell(rec.ticketId)).append(',')
              .append(csvCell(rec.transactionId)).append(',')
              .append(csvCell(rec.usn)).append(',')
              .append(csvCell(rec.name)).append(',')
              .append(csvCell(rec.collegeName)).append(',')
              .append(csvCell(rec.eventId)).append(',')
              .append(csvCell(rec.eventTitle)).append(',')
              .append(csvCell(rec.track.name())).append(',')
              .append(csvCell(rec.participantType)).append(',')
              .append(rec.amountPaid).append(',')
              .append(csvCell(rec.paymentMethod)).append(',')
              .append(csvCell("R" + rec.row + "-S" + rec.seat)).append(',')
              .append(rec.checkedIn ? "Yes" : "No").append(',')
              .append(csvCell(rec.registeredAt)).append('\n');
        }
        return sb.toString();
    }

    public synchronized String buildStateJson(String requestedEventId, String actorUsername) {
        String actor = actorUsername == null ? "" : actorUsername.trim().toLowerCase();
        boolean isOrganizer = !actor.isEmpty();

        FestEvent selected = getEventOrDefault(requestedEventId);
        SeatBooking venue = selected != null ? eventSeats.get(selected.id) : null;
        boolean ownsSelected = isOrganizer && selected != null && selected.createdBy.equalsIgnoreCase(actor);

        int myBookingsCount = 0;
        int checkedInCount = 0;
        int totalRevenue = 0;
        if (isOrganizer) {
            for (BookingRecord rec : records) {
                FestEvent ev = events.get(rec.eventId);
                if (ev != null && ev.createdBy.equalsIgnoreCase(actor)) {
                    myBookingsCount++;
                    if (rec.checkedIn) checkedInCount++;
                    totalRevenue += rec.amountPaid;
                }
            }
        }

        StringBuilder sb = new StringBuilder();
        sb.append("{");
        sb.append("\"supabaseConnected\":").append(supabaseConnected).append(",");
        sb.append("\"storageMode\":\"").append(escapeJson(storageMode)).append("\",");
        sb.append("\"organizer\":\"").append(escapeJson(actor)).append("\",");
        sb.append("\"selectedEventId\":\"").append(selected != null ? escapeJson(selected.id) : "").append("\",");
        sb.append("\"stats\":{");
        sb.append("\"totalRegistered\":").append(myBookingsCount).append(",");
        sb.append("\"totalEvents\":").append(events.size()).append(",");
        sb.append("\"eventBooked\":").append(venue != null ? venue.getBookedCount() : 0).append(",");
        sb.append("\"eventTotal\":").append(venue != null ? venue.getTotalSeats() : 0).append(",");
        sb.append("\"checkedIn\":").append(checkedInCount).append(",");
        sb.append("\"revenue\":").append(totalRevenue);
        sb.append("},");

        sb.append("\"events\":[");
        int idx = 0;
        for (FestEvent ev : events.values()) {
            if (idx++ > 0) sb.append(",");
            SeatBooking sbVenue = eventSeats.get(ev.id);
            int free = sbVenue.getTotalSeats() - sbVenue.getBookedCount();
            boolean isOwner = isOrganizer && ev.createdBy.equalsIgnoreCase(actor);
            sb.append("{")
              .append("\"id\":\"").append(escapeJson(ev.id)).append("\",")
              .append("\"title\":\"").append(escapeJson(ev.title)).append("\",")
              .append("\"track\":\"").append(ev.track.name()).append("\",")
              .append("\"criteria\":\"").append(escapeJson(ev.criteria)).append("\",")
              .append("\"schedule\":\"").append(escapeJson(ev.schedule)).append("\",")
              .append("\"collegeFee\":").append(ev.collegeFee).append(",")
              .append("\"externalFee\":").append(ev.externalFee).append(",")
              .append("\"maxTeamSize\":").append(ev.maxTeamSize).append(",")
              .append("\"createdBy\":\"").append(escapeJson(ev.createdBy)).append("\",")
              .append("\"isOwner\":").append(isOwner).append(",")
              .append("\"freeSeats\":").append(free).append(",")
              .append("\"totalSeats\":").append(sbVenue.getTotalSeats())
              .append("}");
        }
        sb.append("],");

        sb.append("\"seatGrid\":[");
        if (selected != null) {
            for (int r = 1; r <= ROWS; r++) {
                if (r > 1) sb.append(",");
                sb.append("[");
                for (int c = 1; c <= COLS; c++) {
                    if (c > 1) sb.append(",");
                    BookingRecord holder = findByEventSeat(selected.id, r, c);
                    if (holder == null) {
                        sb.append("{\"row\":").append(r)
                          .append(",\"seat\":").append(c)
                          .append(",\"booked\":false}");
                    } else if (ownsSelected) {
                        sb.append("{\"row\":").append(r)
                          .append(",\"seat\":").append(c)
                          .append(",\"booked\":true")
                          .append(",\"ticketId\":\"").append(escapeJson(holder.ticketId)).append("\"")
                          .append(",\"usn\":\"").append(escapeJson(holder.usn)).append("\"")
                          .append(",\"name\":\"").append(escapeJson(holder.name)).append("\"")
                          .append(",\"collegeName\":\"").append(escapeJson(holder.collegeName)).append("\"")
                          .append(",\"checkedIn\":").append(holder.checkedIn)
                          .append("}");
                    } else {
                        sb.append("{\"row\":").append(r)
                          .append(",\"seat\":").append(c)
                          .append(",\"booked\":true")
                          .append(",\"checkedIn\":").append(holder.checkedIn)
                          .append("}");
                    }
                }
                sb.append("]");
            }
        }
        sb.append("],");

        sb.append("\"bookings\":[");
        if (isOrganizer) {
            boolean first = true;
            for (int i = records.size() - 1; i >= 0; i--) {
                BookingRecord rec = records.get(i);
                FestEvent ev = events.get(rec.eventId);
                if (ev == null || !ev.createdBy.equalsIgnoreCase(actor)) {
                    continue;
                }
                if (!first) sb.append(",");
                first = false;
                sb.append(recordToJson(rec));
            }
        }
        sb.append("]");
        sb.append("}");
        return sb.toString();
    }

    public static String recordToJson(BookingRecord rec) {
        return "{\"ticketId\":\"" + escapeJson(rec.ticketId) + "\""
                + ",\"transactionId\":\"" + escapeJson(rec.transactionId) + "\""
                + ",\"usn\":\"" + escapeJson(rec.usn) + "\""
                + ",\"name\":\"" + escapeJson(rec.name) + "\""
                + ",\"collegeName\":\"" + escapeJson(rec.collegeName) + "\""
                + ",\"eventId\":\"" + escapeJson(rec.eventId) + "\""
                + ",\"eventTitle\":\"" + escapeJson(rec.eventTitle) + "\""
                + ",\"track\":\"" + escapeJson(rec.track.name()) + "\""
                + ",\"participantType\":\"" + escapeJson(rec.participantType) + "\""
                + ",\"amountPaid\":" + rec.amountPaid
                + ",\"paymentMethod\":\"" + escapeJson(rec.paymentMethod) + "\""
                + ",\"paymentRef\":\"" + escapeJson(rec.paymentRef) + "\""
                + ",\"row\":" + rec.row
                + ",\"seat\":" + rec.seat
                + ",\"checkedIn\":" + rec.checkedIn
                + ",\"registeredAt\":\"" + escapeJson(rec.registeredAt) + "\"}";
    }

    private int[] findNextFreeSeat(SeatBooking venue) {
        for (int r = 1; r <= ROWS; r++) {
            for (int c = 1; c <= COLS; c++) {
                if (!venue.isBooked(r, c)) {
                    return new int[]{r, c};
                }
            }
        }
        return null;
    }

    private BookingRecord findByTicketId(String ticketId) {
        if (ticketId == null) return null;
        for (BookingRecord rec : records) {
            if (rec.ticketId.equalsIgnoreCase(ticketId.trim())) {
                return rec;
            }
        }
        return null;
    }

    private BookingRecord findByEventSeat(String eventId, int row, int seat) {
        for (BookingRecord rec : records) {
            if (rec.eventId.equals(eventId) && rec.row == row && rec.seat == seat) {
                return rec;
            }
        }
        return null;
    }

    private static String generateTransactionId() {
        int rand = ThreadLocalRandom.current().nextInt(100000, 999999);
        return "TXN" + rand;
    }

    private static String maskPaymentRef(String method, String ref) {
        String m = method.trim().toUpperCase();
        String r = ref.trim();
        if ("CARD".equals(m)) {
            String digits = r.replaceAll("[\\s-]", "");
            if (digits.length() >= 4) {
                return "Card **** " + digits.substring(digits.length() - 4);
            }
        }
        return r;
    }

    private void loadOrganizersFromDisk() {
        if (!Files.exists(organizersPath)) {
            return;
        }
        try {
            for (String line : Files.readAllLines(organizersPath, StandardCharsets.UTF_8)) {
                if (line.trim().isEmpty()) continue;
                String[] p = line.split("\t", -1);
                if (p.length >= 2) {
                    organizerHashes.put(unescapeField(p[0]).toLowerCase(), unescapeField(p[1]));
                }
            }
        } catch (Exception e) {
            System.err.println("Warning: could not read organizers.tsv: " + e.getMessage());
        }
    }

    private void saveOrganizersToDisk() {
        try {
            Path parent = organizersPath.getParent();
            if (parent != null) Files.createDirectories(parent);
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, String> entry : organizerHashes.entrySet()) {
                sb.append(escapeField(entry.getKey())).append('\t')
                  .append(escapeField(entry.getValue())).append('\n');
            }
            Files.writeString(organizersPath, sb.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            System.err.println("Warning: could not save organizers: " + e.getMessage());
        }
    }

    private void loadEventsFromDisk() {
        if (!Files.exists(eventsPath)) {
            return;
        }
        try {
            List<String> lines = Files.readAllLines(eventsPath, StandardCharsets.UTF_8);
            for (String line : lines) {
                if (line.trim().isEmpty()) continue;
                String[] p = line.split("\t", -1);
                if (p.length < 8) continue;
                String creator = p.length >= 9 ? unescapeField(p[8]) : "organizer";
                FestEvent ev = new FestEvent(
                        unescapeField(p[0]),
                        unescapeField(p[1]),
                        EventTrack.valueOf(p[2]),
                        unescapeField(p[3]),
                        unescapeField(p[4]),
                        Integer.parseInt(p[5]),
                        Integer.parseInt(p[6]),
                        Integer.parseInt(p[7]),
                        creator
                );
                events.put(ev.id, ev);
                eventSeats.put(ev.id, new SeatBooking(ROWS, COLS));
                updateNextEventNum(ev.id);
            }
        } catch (Exception e) {
            System.err.println("Warning: could not read events.tsv: " + e.getMessage());
        }
    }

    private void updateNextEventNum(String id) {
        if (id != null && id.startsWith("EVT-")) {
            try {
                int num = Integer.parseInt(id.substring(4));
                if (num >= nextEventNumber) {
                    nextEventNumber = num + 1;
                }
            } catch (NumberFormatException ignored) {
            }
        }
    }

    private void saveEventsToDisk() {
        try {
            Path parent = eventsPath.getParent();
            if (parent != null) Files.createDirectories(parent);
            StringBuilder sb = new StringBuilder();
            for (FestEvent ev : events.values()) {
                sb.append(escapeField(ev.id)).append('\t')
                  .append(escapeField(ev.title)).append('\t')
                  .append(ev.track.name()).append('\t')
                  .append(escapeField(ev.criteria)).append('\t')
                  .append(escapeField(ev.schedule)).append('\t')
                  .append(ev.collegeFee).append('\t')
                  .append(ev.externalFee).append('\t')
                  .append(ev.maxTeamSize).append('\t')
                  .append(escapeField(ev.createdBy)).append('\n');
            }
            Files.writeString(eventsPath, sb.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            System.err.println("Warning: could not save events: " + e.getMessage());
        }
    }

    private void loadBookingsFromDisk() {
        if (!Files.exists(bookingsPath)) {
            return;
        }
        try {
            List<String> lines = Files.readAllLines(bookingsPath, StandardCharsets.UTF_8);
            for (String line : lines) {
                if (line.trim().isEmpty()) continue;
                String[] p = line.split("\t", -1);
                if (p.length < 16) continue;
                String ticketId = unescapeField(p[0]);
                String txnId = unescapeField(p[1]);
                String usn = unescapeField(p[2]).toUpperCase();
                String name = unescapeField(p[3]);
                String collegeName = unescapeField(p[4]);
                String eventId = unescapeField(p[5]);
                String eventTitle = unescapeField(p[6]);
                EventTrack track = EventTrack.valueOf(p[7]);
                String pType = unescapeField(p[8]);
                int amountPaid = Integer.parseInt(p[9]);
                String payMethod = unescapeField(p[10]);
                String payRef = unescapeField(p[11]);
                int row = Integer.parseInt(p[12]);
                int seat = Integer.parseInt(p[13]);
                boolean checkedIn = Boolean.parseBoolean(p[14]);
                String registeredAt = unescapeField(p[15]);

                SeatBooking venue = eventSeats.get(eventId);
                if (venue != null && !venue.isBooked(row, seat)) {
                    venue.bookSeatOrThrow(row, seat);
                    registeredUSNs.add(usn);
                    records.add(new BookingRecord(
                            ticketId, txnId, usn, name, collegeName,
                            eventId, eventTitle, track, pType, amountPaid,
                            payMethod, payRef, row, seat, checkedIn, registeredAt
                    ));
                    if (ticketId.startsWith("TF-")) {
                        try {
                            int num = Integer.parseInt(ticketId.substring(3));
                            if (num >= nextTicketNumber) nextTicketNumber = num + 1;
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
            }
        } catch (Exception e) {
            System.err.println("Warning: could not load bookings.tsv: " + e.getMessage());
        }
    }

    private void saveBookingsToDisk() {
        try {
            Path parent = bookingsPath.getParent();
            if (parent != null) Files.createDirectories(parent);
            StringBuilder sb = new StringBuilder();
            for (BookingRecord rec : records) {
                sb.append(escapeField(rec.ticketId)).append('\t')
                  .append(escapeField(rec.transactionId)).append('\t')
                  .append(escapeField(rec.usn)).append('\t')
                  .append(escapeField(rec.name)).append('\t')
                  .append(escapeField(rec.collegeName)).append('\t')
                  .append(escapeField(rec.eventId)).append('\t')
                  .append(escapeField(rec.eventTitle)).append('\t')
                  .append(rec.track.name()).append('\t')
                  .append(escapeField(rec.participantType)).append('\t')
                  .append(rec.amountPaid).append('\t')
                  .append(escapeField(rec.paymentMethod)).append('\t')
                  .append(escapeField(rec.paymentRef)).append('\t')
                  .append(rec.row).append('\t')
                  .append(rec.seat).append('\t')
                  .append(rec.checkedIn).append('\t')
                  .append(escapeField(rec.registeredAt)).append('\n');
            }
            Files.writeString(bookingsPath, sb.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            System.err.println("Warning: could not save bookings: " + e.getMessage());
        }
    }

    private static String escapeField(String val) {
        if (val == null) return "";
        return val.replace("\\", "\\\\")
                .replace("\t", " ")
                .replace("\n", " ")
                .replace("\r", "");
    }

    private static String unescapeField(String val) {
        return val.replace("\\\\", "\\");
    }

    private static String csvCell(String val) {
        if (val == null) return "\"\"";
        return "\"" + val.replace("\"", "\"\"") + "\"";
    }

    private static String escapeJson(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r");
    }
}
