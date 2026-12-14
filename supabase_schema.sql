-- Run this SQL in your Supabase project's SQL Editor (https://supabase.com/dashboard)

CREATE TABLE IF NOT EXISTS fest_organizers (
    username TEXT PRIMARY KEY,
    password_hash TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS fest_events (
    id TEXT PRIMARY KEY,
    title TEXT NOT NULL,
    track TEXT NOT NULL,
    criteria TEXT NOT NULL,
    schedule TEXT NOT NULL,
    college_fee INTEGER NOT NULL CHECK (college_fee >= 0),
    external_fee INTEGER NOT NULL CHECK (external_fee >= 0),
    max_team_size INTEGER NOT NULL CHECK (max_team_size BETWEEN 1 AND 10),
    created_by TEXT NOT NULL DEFAULT 'organizer',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

ALTER TABLE fest_events ADD COLUMN IF NOT EXISTS created_by TEXT NOT NULL DEFAULT 'organizer';

CREATE TABLE IF NOT EXISTS fest_bookings (
    ticket_id TEXT PRIMARY KEY,
    transaction_id TEXT NOT NULL,
    usn TEXT NOT NULL UNIQUE,
    name TEXT NOT NULL,
    college_name TEXT NOT NULL,
    event_id TEXT NOT NULL REFERENCES fest_events(id) ON DELETE CASCADE,
    event_title TEXT NOT NULL,
    track TEXT NOT NULL,
    participant_type TEXT NOT NULL,
    amount_paid INTEGER NOT NULL CHECK (amount_paid >= 0),
    payment_method TEXT NOT NULL,
    payment_ref TEXT NOT NULL,
    seat_row INTEGER NOT NULL,
    seat_num INTEGER NOT NULL,
    checked_in BOOLEAN NOT NULL DEFAULT FALSE,
    registered_at TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (event_id, seat_row, seat_num)
);

-- Enable Row Level Security and allow API access for the portal
GRANT USAGE ON SCHEMA public TO anon, authenticated;
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE public.fest_organizers TO anon, authenticated;
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE public.fest_events TO anon, authenticated;
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE public.fest_bookings TO anon, authenticated;

ALTER TABLE fest_organizers ENABLE ROW LEVEL SECURITY;
ALTER TABLE fest_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE fest_bookings ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS "Allow all fest_organizers access" ON fest_organizers;
CREATE POLICY "Allow all fest_organizers access"
    ON fest_organizers FOR ALL
    USING (true)
    WITH CHECK (true);

DROP POLICY IF EXISTS "Allow all fest_events access" ON fest_events;
CREATE POLICY "Allow all fest_events access"
    ON fest_events FOR ALL
    USING (true)
    WITH CHECK (true);

DROP POLICY IF EXISTS "Allow all fest_bookings access" ON fest_bookings;
CREATE POLICY "Allow all fest_bookings access"
    ON fest_bookings FOR ALL
    USING (true)
    WITH CHECK (true);
