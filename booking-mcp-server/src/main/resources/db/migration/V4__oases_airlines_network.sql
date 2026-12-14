-- Oases Airlines (OX), hub Dubai (DXB), fares in AED (ADR 0013, docs/db-schema.md section 3).
-- Everything here is made up: real airport codes and time zones, a fictional carrier,
-- fictional schedule and fares, fictional people (example.com).
-- V1 to V3 are applied history and stay as they are. V4 deletes the old Aurora Air seed
-- (and anything created on top of it), then inserts the new one. Fresh start, no conversion.
-- Dates are relative to the day this migration runs (CURRENT_DATE), so there are always
-- flights in the next 30 days. The data ages as days pass: re-seed before a demo (make reset).

-- 1. Delete everything in this schema. One statement lists every table that references another,
--    so no CASCADE is needed. RESTART IDENTITY makes new ids start at 1 again.
TRUNCATE outbox_event, support_ticket, confirmation_token, passenger, booking, fare, flight, airport
    RESTART IDENTITY;

-- 2. Flight numbers are OX plus 1 to 4 digits. Plain DROP (no IF EXISTS): a wrong name must fail loudly.
ALTER TABLE flight DROP CONSTRAINT flight_flight_number_check;
ALTER TABLE flight ADD CONSTRAINT flight_flight_number_check CHECK (flight_number ~ '^OX[0-9]{1,4}$');

-- 3. Currency lives in data only. The seed writes 'AED' explicitly; the default is for rows inserted by hand.
ALTER TABLE fare ALTER COLUMN currency SET DEFAULT 'AED';

-- 4. Airports: the hub plus 12 spokes. Sydney's country code AU is Australia, not the old airline code.
INSERT INTO airport (code, name, city, country_code, time_zone) VALUES
    ('DXB', 'Dubai International',                       'Dubai',        'AE', 'Asia/Dubai'),
    ('LHR', 'London Heathrow',                           'London',       'GB', 'Europe/London'),
    ('CDG', 'Paris Charles de Gaulle',                   'Paris',        'FR', 'Europe/Paris'),
    ('FRA', 'Frankfurt am Main',                         'Frankfurt',    'DE', 'Europe/Berlin'),
    ('CAI', 'Cairo International',                       'Cairo',        'EG', 'Africa/Cairo'),
    ('RUH', 'King Khalid International',                 'Riyadh',       'SA', 'Asia/Riyadh'),
    ('BOM', 'Chhatrapati Shivaji Maharaj International', 'Mumbai',       'IN', 'Asia/Kolkata'),
    ('DEL', 'Indira Gandhi International',               'Delhi',        'IN', 'Asia/Kolkata'),
    ('BKK', 'Bangkok Suvarnabhumi',                      'Bangkok',      'TH', 'Asia/Bangkok'),
    ('SIN', 'Singapore Changi',                          'Singapore',    'SG', 'Asia/Singapore'),
    ('SYD', 'Sydney Kingsford Smith',                    'Sydney',       'AU', 'Australia/Sydney'),
    ('JFK', 'New York JFK',                              'New York',     'US', 'America/New_York'),
    ('JNB', 'O. R. Tambo International',                 'Johannesburg', 'ZA', 'Africa/Johannesburg');

-- 5. Flights: hub and spoke, every flight starts or ends in Dubai, one flight per route and direction
--    per day at a fixed local time. day_offset counts days from today in the ORIGIN airport's local date.
--    departure = (local date + local time) read in the origin time zone, so DST is handled by Postgres.
--    days: DAILY = offsets 0..30, EVEN = 0, 2, ..., 30 (16 flights), ODD = 1, 3, ..., 29 (15 flights).
--    Flight numbers: first digit = region (1 Europe, 2 Middle East and Africa, 3 India, 4 Asia-Pacific,
--    5 Americas), odd leaves Dubai. 900 to 999 are never used here: tests insert their own flights there.
INSERT INTO flight (flight_number, origin, destination, departure_time, arrival_time, status, delay_minutes)
SELECT s.flight_number, s.origin, s.destination,
       dep.departure_time, dep.departure_time + make_interval(mins => s.block_minutes),
       'SCHEDULED', 0
FROM (VALUES
    -- flight_number, origin, destination, local_time, block_minutes, days
    ('OX101', 'DXB', 'LHR', time '14:30', 460, 'DAILY'),
    ('OX102', 'LHR', 'DXB', time '20:30', 415, 'DAILY'),
    ('OX111', 'DXB', 'CDG', time '09:00', 445, 'DAILY'),
    ('OX112', 'CDG', 'DXB', time '15:30', 400, 'DAILY'),
    ('OX121', 'DXB', 'FRA', time '08:15', 415, 'DAILY'),
    ('OX122', 'FRA', 'DXB', time '14:00', 375, 'DAILY'),
    ('OX201', 'DXB', 'CAI', time '07:30', 230, 'DAILY'),
    ('OX202', 'CAI', 'DXB', time '11:00', 215, 'DAILY'),
    ('OX211', 'DXB', 'RUH', time '10:45', 115, 'DAILY'),
    ('OX212', 'RUH', 'DXB', time '13:00', 105, 'DAILY'),
    ('OX221', 'DXB', 'JNB', time '10:15', 490, 'EVEN'),
    ('OX222', 'JNB', 'DXB', time '19:00', 470, 'ODD'),
    ('OX301', 'DXB', 'BOM', time '15:20', 185, 'DAILY'),
    ('OX302', 'BOM', 'DXB', time '09:15', 200, 'DAILY'),
    ('OX311', 'DXB', 'DEL', time '10:00', 210, 'DAILY'),
    ('OX312', 'DEL', 'DXB', time '17:30', 230, 'DAILY'),
    ('OX401', 'DXB', 'BKK', time '09:40', 370, 'DAILY'),
    ('OX402', 'BKK', 'DXB', time '21:00', 405, 'DAILY'),
    ('OX411', 'DXB', 'SIN', time '08:45', 445, 'DAILY'),
    ('OX412', 'SIN', 'DXB', time '22:30', 460, 'DAILY'),
    ('OX421', 'DXB', 'SYD', time '10:00', 835, 'EVEN'),
    ('OX422', 'SYD', 'DXB', time '21:15', 890, 'ODD'),
    ('OX501', 'DXB', 'JFK', time '08:30', 850, 'EVEN'),
    ('OX502', 'JFK', 'DXB', time '22:45', 750, 'ODD')
) AS s(flight_number, origin, destination, local_time, block_minutes, days)
JOIN airport a ON a.code = s.origin
CROSS JOIN generate_series(0, 30) AS d(day_offset)
CROSS JOIN LATERAL (
    SELECT ((CURRENT_DATE + d.day_offset) + s.local_time) AT TIME ZONE a.time_zone AS departure_time
) AS dep
WHERE s.days = 'DAILY'
   OR (s.days = 'EVEN' AND d.day_offset % 2 = 0)
   OR (s.days = 'ODD'  AND d.day_offset % 2 = 1);

-- 6. Status demo cases (both flights leave Dubai, so their dates are read in Asia/Dubai):
--    OX101 today is delayed 45 minutes; OX111 today is cancelled.
UPDATE flight SET status = 'DELAYED', delay_minutes = 45
WHERE flight_number = 'OX101'
  AND (departure_time AT TIME ZONE 'Asia/Dubai')::date = CURRENT_DATE;

UPDATE flight SET status = 'CANCELLED'
WHERE flight_number = 'OX111'
  AND (departure_time AT TIME ZONE 'Asia/Dubai')::date = CURRENT_DATE;

-- 7. Fares: 3 classes per flight. AED, per passenger, taxes included, one price per route band and
--    class, the same in both directions. Seats per flight: Saver 6, Flex 8, Business 4.
--    Only Saver is non-refundable. Every flight has Dubai at one end, so exactly one price row matches.
INSERT INTO fare (flight_id, fare_class, price_amount, currency, refundable, seats_total, seats_available)
SELECT f.id, c.fare_class, c.price_amount, 'AED', c.refundable, c.seats, c.seats
FROM flight f
JOIN (VALUES
    -- spoke, saver, flex, business
    ('RUH',  650.00, 1150.00,  2850.00),   -- Gulf
    ('CAI',  950.00, 1650.00,  4450.00),   -- regional
    ('BOM',  950.00, 1650.00,  4450.00),
    ('DEL',  950.00, 1650.00,  4450.00),
    ('LHR', 2150.00, 3550.00, 10950.00),   -- long-haul
    ('CDG', 2150.00, 3550.00, 10950.00),
    ('FRA', 2150.00, 3550.00, 10950.00),
    ('BKK', 2150.00, 3550.00, 10950.00),
    ('SIN', 2150.00, 3550.00, 10950.00),
    ('JNB', 2150.00, 3550.00, 10950.00),
    ('JFK', 3250.00, 5250.00, 16950.00),   -- ultra-long-haul
    ('SYD', 3250.00, 5250.00, 16950.00)
) AS p(spoke, saver, flex, business)
  ON p.spoke IN (f.origin, f.destination)
CROSS JOIN LATERAL (VALUES
    ('ECONOMY_SAVER', p.saver,    false, 6),
    ('ECONOMY_FLEX',  p.flex,     true,  8),
    ('BUSINESS',      p.business, true,  4)
) AS c(fare_class, price_amount, refundable, seats);

-- 8. Inventory demo cases (OX101 DXB-LHR, dates in Dubai local time):
--    +2 days: Saver is sold out; +3 days: Business has 1 seat left (2 passengers get NOT_ENOUGH_SEATS).
UPDATE fare SET seats_available = 0
WHERE fare_class = 'ECONOMY_SAVER'
  AND flight_id = (SELECT id FROM flight
                   WHERE flight_number = 'OX101'
                     AND (departure_time AT TIME ZONE 'Asia/Dubai')::date = CURRENT_DATE + 2);

UPDATE fare SET seats_available = 1
WHERE fare_class = 'BUSINESS'
  AND flight_id = (SELECT id FROM flight
                   WHERE flight_number = 'OX101'
                     AND (departure_time AT TIME ZONE 'Asia/Dubai')::date = CURRENT_DATE + 3);

-- 9. Sample bookings (same references, people and emails as the old seed).
--    total_amount = price per passenger * passengers; seats are decremented below.
INSERT INTO booking (reference, fare_id, contact_email, passenger_count, total_amount, currency, status, created_at)
SELECT b.reference, fa.id, b.contact_email, b.passenger_count, fa.price_amount * b.passenger_count, fa.currency,
       'CONFIRMED', now() - interval '2 days'
FROM (VALUES
    -- reference, flight_number, origin, day_offset, fare_class, contact_email, passenger_count
    ('K7Q2ZP', 'OX101', 'DXB', 5, 'ECONOMY_SAVER', 'jane.doe@example.com', 1),
    ('P9X3LM', 'OX102', 'LHR', 6, 'ECONOMY_FLEX',  'jane.doe@example.com', 1),
    ('R4T8WN', 'OX111', 'DXB', 3, 'ECONOMY_FLEX',  'john.roe@example.com', 2)
) AS b(reference, flight_number, origin, day_offset, fare_class, contact_email, passenger_count)
JOIN airport a  ON a.code = b.origin
JOIN flight f   ON f.flight_number = b.flight_number
               AND (f.departure_time AT TIME ZONE a.time_zone)::date = CURRENT_DATE + b.day_offset
JOIN fare fa    ON fa.flight_id = f.id AND fa.fare_class = b.fare_class;

INSERT INTO passenger (booking_id, position, first_name, last_name)
SELECT bk.id, p.position, p.first_name, p.last_name
FROM (VALUES
    ('K7Q2ZP', 1, 'Jane', 'Doe'),
    ('P9X3LM', 1, 'Jane', 'Doe'),
    ('R4T8WN', 1, 'John', 'Roe'),
    ('R4T8WN', 2, 'Mary', 'Roe')
) AS p(reference, position, first_name, last_name)
JOIN booking bk ON bk.reference = p.reference;

UPDATE fare SET seats_available = fare.seats_available - bk.passenger_count
FROM booking bk
WHERE bk.fare_id = fare.id;
