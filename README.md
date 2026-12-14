# Team 03 | Tech-Fest Seat Booker

A Java 17 web and console application for managing college tech-fest hackathons, events, seat bookings, mandatory participant college verification, and online payments without duplicate USNs or double booking.

---

## Features

- **Event Creator Authentication & Ownership (Role-Based Access Control)**:
  - **Public Participants**: Land on **Book & Pay** to browse events, pick seats, enter details + mandatory College Name, pay online, and print their own Entry Pass. They cannot create events, delete events, or view other participants' records.
  - **Event Creators / Organizers**: Click **Organizer Login** to sign in or register with a username and password (no invite code needed). Passwords are salted SHA-256 hashed and stored in `fest_organizers` / `data/organizers.tsv`.
  - **Per-Event Ownership**: Each event tracks `created_by`. Only the organizer who created an event can delete it, clear its bookings, check in attendees, cancel tickets, or export its registrations (`403 Forbidden` otherwise).
- **Interactive Web Portal (`http://localhost:8080`)** built with JDK 17's built-in `HttpServer` (no external frameworks required):
  - **1. Create Event**: Event Creator defines each event/hackathon (Title, Category, Schedule, Eligibility Criteria, College/External Fees, Max Team Size) and can manage or delete created events.
  - **2. Book & Pay**: Pick a created event, review its criteria & fees, choose a seat on its 4×6 seat map, select **Individual** or **Team Registration**, enter participant details (including **mandatory College Name**), and complete **UPI / Card / Net Banking** checkout to get a printable Entry Pass (`TF-1001`, ...).
  - **3. Registrations & Check-In**: View live revenue/check-in metrics, search & filter participants, toggle gate check-in, cancel/release seats, and export to CSV (`/api/export.csv`).
- **Supabase PostgreSQL Database Integration (with Automatic Local Fallback)**:
  - Uses [SupabaseClient.java](file:///c:/Users/Thrupthi/JAVA/src/com/fest/booking/SupabaseClient.java) (JDK 17 built-in `HttpClient`) against Supabase PostgREST (`fest_events` and `fest_bookings` tables defined in [supabase_schema.sql](file:///c:/Users/Thrupthi/JAVA/supabase_schema.sql)).
  - Reads `SUPABASE_URL` and `SUPABASE_KEY` from environment variables or a `.env` file (see [.env.example](file:///c:/Users/Thrupthi/JAVA/.env.example)).
  - Automatically falls back to local `data/events.tsv` and `data/bookings.tsv` if `.env` is not configured yet.
- **Strict Input Validation**:
  - **Name**: Alphabetic letters and spaces only (`^[A-Za-z]+(\s+[A-Za-z]+)*$`)—numbers and symbols are rejected.
  - **USN**: 4–20 alphanumeric characters (`^[A-Za-z0-9]{4,20}$`), with duplicate USN protection (`DuplicateUSNException`).
  - **College Name**: Mandatory valid college name (`3–80` characters, must include letters).
  - **Seats**: Double-booking protection (`SeatTakenException`).

---

## Project Structure

```text
JAVA/
├── pom.xml
├── README.md
└── src/com/fest/
    ├── booking/
    │   ├── FestDataStore.java        # Persistent events/bookings store, team booking, CSV export
    │   ├── Main.java                 # Console menu for seat booking & team fee
    │   ├── RegistrationDesk.java     # Synchronized booking with wait() / notifyAll()
    │   ├── SeatBooking.java          # 2D seat matrix, SeatDisplay inner class, SeatTakenException
    │   ├── TeamFee.java              # Recursive team bundle fee calculator
    │   ├── ThreadDemo.java           # Console multithreading demo
    │   └── WebServer.java            # Built-in HTTP server & web UI
    ├── events/
    │   └── EventTrack.java           # Enum: HACKATHON, LAN_GAMING, ROBO_RACE, UI_UX
    ├── exception/
    │   ├── DuplicateUSNException.java
    │   └── SeatTakenException.java
    └── participant/
        ├── CollegeStudent.java       # Subclass of FestParticipant
        ├── ExternalStudent.java      # Subclass of FestParticipant
        ├── FestParticipant.java      # Base participant class
        ├── InputDemo.java            # Console demo for pipe-delimited parsing
        ├── Member2Test.java          # Console demo for hierarchy & Registerable
        ├── ParticipantInput.java     # Parses "USN|Name|Event" (e.g. "4MW24CS045|Ananya|HACKATHON")
        ├── ParticipantValidator.java # Validates USN, alphabetic name, college name, payment & duplicate USN
        └── Registerable.java         # Registration interface
```

---

## Java Concepts & Module Mapping

| Concept | Implementation |
| --- | --- |
| **Packages** | `com.fest.events`, `com.fest.participant`, `com.fest.booking`, `com.fest.exception` |
| **Arrays, Recursion & Inner Class** | `SeatBooking` (`seats[row][seat]`, `SeatDisplay`), `TeamFee.calculateFee(members)` |
| **Inheritance & Interface** | `FestParticipant` -> `CollegeStudent`, `ExternalStudent` (`@Override getEntryFee()`), `Registerable` |
| **Custom Exceptions & Validation** | `SeatTakenException`, `DuplicateUSNException`, `ParticipantValidator` |
| **Threads & Synchronization** | `RegistrationDesk` (`synchronized`, `wait()`, `notifyAll()`), `ThreadDemo` (`join()`) |
| **Enum & String Handling** | `EventTrack`, `ParticipantInput.parse("4MW24CS045|Ananya|HACKATHON")` |

---

## Supabase Database Setup

1. Create a free project on [Supabase](https://supabase.com/dashboard).
2. Open **SQL Editor** in Supabase and run the script in [supabase_schema.sql](file:///c:/Users/Thrupthi/JAVA/supabase_schema.sql) to create `fest_events` and `fest_bookings`.
3. Copy [.env.example](file:///c:/Users/Thrupthi/JAVA/.env.example) to `.env` in `c:\Users\Thrupthi\JAVA` and paste your **Project URL** (`SUPABASE_URL`) and **API Key** (`SUPABASE_KEY`).
4. Start the server—the header badge will switch to **`DB: Supabase`** once connected.

---

## Prerequisites

- **Java Development Kit (JDK) 17** or higher (`javac` and `java` on PATH)

---

## How to Compile & Run

### 1. Compile (PowerShell)
```powershell
cd c:\Users\Thrupthi\JAVA
javac -d out -sourcepath src (Get-ChildItem -Path src -Filter *.java -Recurse | ForEach-Object { $_.FullName })
```

### 2. Run the Web Application
```powershell
java -cp out com.fest.booking.WebServer
```
The terminal displays your clickable local URL (automatically falls back to `8081`–`8090` if `8080` is busy):
```text
====================================================
  Team 03 | Tech-Fest Seat Booker
  Running link: http://localhost:8080
  Press Ctrl+C in this terminal to stop.
====================================================
```
Hold **Ctrl** and click the link in the terminal to open the portal in your browser. Press **Ctrl+C** to stop the server.

### 3. Run Console Demos (Optional)
- **Seat Booker & Team Fee CLI**:
  ```powershell
  java -cp out com.fest.booking.Main
  ```
- **Participant Hierarchy CLI**:
  ```powershell
  java -cp out com.fest.participant.Member2Test
  ```
- **Pipe Input Parser CLI** (sample input: `4MW24CS045|Ananya|HACKATHON`):
  ```powershell
  java -cp out com.fest.participant.InputDemo
  ```
- **Multithreading Race CLI**:
  ```powershell
  java -cp out com.fest.booking.ThreadDemo
  ```
