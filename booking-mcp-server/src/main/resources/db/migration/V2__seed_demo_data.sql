-- Demo data for the fictional airline Aurora Air (AU). Everything here is made up.
-- Real airport codes, fictional carrier, fictional fares, fictional people (example.com).
-- Dates are relative to the day this migration runs (CURRENT_DATE), so there are always
-- flights in the next 30 days. The data ages as days pass: re-seed before a demo (make reset).

INSERT INTO airport (code, name, city, country_code, time_zone) VALUES
    ('AMS', 'Amsterdam Schiphol',     'Amsterdam', 'NL', 'Europe/Amsterdam'),
    ('LHR', 'London Heathrow',        'London',    'GB', 'Europe/London'),
    ('CDG', 'Paris Charles de Gaulle','Paris',     'FR', 'Europe/Paris'),
    ('FRA', 'Frankfurt am Main',      'Frankfurt', 'DE', 'Europe/Berlin'),
    ('MAD', 'Madrid Barajas',         'Madrid',    'ES', 'Europe/Madrid'),
    ('FCO', 'Rome Fiumicino',         'Rome',      'IT', 'Europe/Rome'),
    ('CPH', 'Copenhagen Kastrup',     'Copenhagen','DK', 'Europe/Copenhagen'),
    ('DUB', 'Dublin',                 'Dublin',    'IE', 'Europe/Dublin'),
    ('JFK', 'New York JFK',           'New York',  'US', 'America/New_York');

-- 32 flights. day_offset = days from today in the ORIGIN airport's local date;
-- local_time = departure time at the origin; block_minutes = flight duration.
-- departure = (local date + local time) read in the origin time zone, so DST is handled by Postgres.
INSERT INTO flight (flight_number, origin, destination, departure_time, arrival_time, status, delay_minutes)
SELECT v.flight_number,
       v.origin,
       v.destination,
       dep.departure_time,
       dep.departure_time + make_interval(mins => v.block_minutes),
       v.status,
       v.delay_minutes
FROM (VALUES
    -- flight_number, origin, destination, day_offset, local_time, block_minutes, status, delay_minutes
    -- AU101 AMS-LHR: the busiest route, 10 days. Today's flight is the "delayed" demo case.
    ('AU101', 'AMS', 'LHR',   0, time '08:30',  75, 'DELAYED',   45),
    ('AU101', 'AMS', 'LHR',   1, time '08:30',  75, 'SCHEDULED',  0),
    ('AU101', 'AMS', 'LHR',   2, time '08:30',  75, 'SCHEDULED',  0),
    ('AU101', 'AMS', 'LHR',   3, time '08:30',  75, 'SCHEDULED',  0),
    ('AU101', 'AMS', 'LHR',   5, time '08:30',  75, 'SCHEDULED',  0),
    ('AU101', 'AMS', 'LHR',   7, time '08:30',  75, 'SCHEDULED',  0),
    ('AU101', 'AMS', 'LHR',  10, time '08:30',  75, 'SCHEDULED',  0),
    ('AU101', 'AMS', 'LHR',  14, time '08:30',  75, 'SCHEDULED',  0),
    ('AU101', 'AMS', 'LHR',  21, time '08:30',  75, 'SCHEDULED',  0),
    ('AU101', 'AMS', 'LHR',  28, time '08:30',  75, 'SCHEDULED',  0),
    -- AU102 LHR-AMS
    ('AU102', 'LHR', 'AMS',   1, time '18:00',  70, 'SCHEDULED',  0),
    ('AU102', 'LHR', 'AMS',   6, time '18:00',  70, 'SCHEDULED',  0),
    ('AU102', 'LHR', 'AMS',   8, time '18:00',  70, 'SCHEDULED',  0),
    ('AU102', 'LHR', 'AMS',  15, time '18:00',  70, 'SCHEDULED',  0),
    ('AU102', 'LHR', 'AMS',  22, time '18:00',  70, 'SCHEDULED',  0),
    -- AU201 AMS-CDG: today's flight is the "cancelled" demo case
    ('AU201', 'AMS', 'CDG',   0, time '09:15',  80, 'CANCELLED',  0),
    ('AU201', 'AMS', 'CDG',   3, time '09:15',  80, 'SCHEDULED',  0),
    ('AU201', 'AMS', 'CDG',   9, time '09:15',  80, 'SCHEDULED',  0),
    ('AU201', 'AMS', 'CDG',  16, time '09:15',  80, 'SCHEDULED',  0),
    ('AU201', 'AMS', 'CDG',  30, time '09:15',  80, 'SCHEDULED',  0),
    -- AU202 CDG-AMS
    ('AU202', 'CDG', 'AMS',   4, time '17:40',  80, 'SCHEDULED',  0),
    ('AU202', 'CDG', 'AMS',  17, time '17:40',  80, 'SCHEDULED',  0),
    -- AU301 AMS-FRA and AU302 FRA-AMS
    ('AU301', 'AMS', 'FRA',   2, time '07:50',  70, 'SCHEDULED',  0),
    ('AU301', 'AMS', 'FRA',  12, time '07:50',  70, 'SCHEDULED',  0),
    ('AU302', 'FRA', 'AMS',   4, time '19:10',  70, 'SCHEDULED',  0),
    ('AU302', 'FRA', 'AMS',  18, time '19:10',  70, 'SCHEDULED',  0),
    -- One-off longer routes
    ('AU401', 'AMS', 'MAD',  19, time '10:05', 160, 'SCHEDULED',  0),
    ('AU501', 'AMS', 'FCO',   8, time '11:20', 145, 'SCHEDULED',  0),
    ('AU601', 'AMS', 'CPH',  11, time '13:00',  80, 'SCHEDULED',  0),
    ('AU701', 'AMS', 'DUB',  25, time '14:30',  95, 'SCHEDULED',  0),
    ('AU901', 'AMS', 'JFK',  14, time '12:00', 500, 'SCHEDULED',  0),
    ('AU902', 'JFK', 'AMS',  21, time '18:30', 435, 'SCHEDULED',  0)
) AS v(flight_number, origin, destination, day_offset, local_time, block_minutes, status, delay_minutes)
JOIN airport a ON a.code = v.origin
CROSS JOIN LATERAL (
    SELECT ((CURRENT_DATE + v.day_offset) + v.local_time) AT TIME ZONE a.time_zone AS departure_time
) AS dep;

-- 3 fare classes per flight. Prices are fictional, EUR, per passenger, taxes included.
-- Seats per flight: Saver 6, Flex 8, Business 4. Only Saver is non-refundable.
INSERT INTO fare (flight_id, fare_class, price_amount, currency, refundable, seats_total, seats_available)
SELECT f.id, c.fare_class, c.price_amount, 'EUR', c.refundable, c.seats, c.seats
FROM flight f
JOIN (VALUES
    -- origin, destination, saver, flex, business
    ('AMS', 'LHR',  89.00, 159.00,  329.00),
    ('LHR', 'AMS',  89.00, 159.00,  329.00),
    ('AMS', 'CDG',  79.00, 149.00,  299.00),
    ('CDG', 'AMS',  79.00, 149.00,  299.00),
    ('AMS', 'FRA',  85.00, 155.00,  310.00),
    ('FRA', 'AMS',  85.00, 155.00,  310.00),
    ('AMS', 'MAD', 119.00, 199.00,  449.00),
    ('AMS', 'FCO', 119.00, 199.00,  449.00),
    ('AMS', 'CPH',  99.00, 169.00,  359.00),
    ('AMS', 'DUB',  99.00, 169.00,  359.00),
    ('AMS', 'JFK', 399.00, 699.00, 2190.00),
    ('JFK', 'AMS', 399.00, 699.00, 2190.00)
) AS p(origin, destination, saver, flex, business)
  ON p.origin = f.origin AND p.destination = f.destination
CROSS JOIN LATERAL (VALUES
    ('ECONOMY_SAVER', p.saver,    false, 6),
    ('ECONOMY_FLEX',  p.flex,     true,  8),
    ('BUSINESS',      p.business, true,  4)
) AS c(fare_class, price_amount, refundable, seats);

-- Inventory demo cases (AU101 AMS-LHR, dates in Amsterdam local time):
--   +2 days: Saver is sold out; +3 days: Business has 1 seat left (2 passengers get NOT_ENOUGH_SEATS).
UPDATE fare SET seats_available = 0
WHERE fare_class = 'ECONOMY_SAVER'
  AND flight_id = (SELECT id FROM flight
                   WHERE flight_number = 'AU101'
                     AND (departure_time AT TIME ZONE 'Europe/Amsterdam')::date = CURRENT_DATE + 2);

UPDATE fare SET seats_available = 1
WHERE fare_class = 'BUSINESS'
  AND flight_id = (SELECT id FROM flight
                   WHERE flight_number = 'AU101'
                     AND (departure_time AT TIME ZONE 'Europe/Amsterdam')::date = CURRENT_DATE + 3);

-- Sample bookings. total_amount = price per passenger * passengers; seats are decremented below.
INSERT INTO booking (reference, fare_id, contact_email, passenger_count, total_amount, currency, status, created_at)
SELECT b.reference, fa.id, b.contact_email, b.passenger_count, fa.price_amount * b.passenger_count, fa.currency,
       'CONFIRMED', now() - interval '2 days'
FROM (VALUES
    -- reference, flight_number, origin, day_offset, fare_class, contact_email, passenger_count
    ('K7Q2ZP', 'AU101', 'AMS', 5, 'ECONOMY_SAVER', 'jane.doe@example.com', 1),
    ('P9X3LM', 'AU102', 'LHR', 6, 'ECONOMY_FLEX',  'jane.doe@example.com', 1),
    ('R4T8WN', 'AU201', 'AMS', 3, 'ECONOMY_FLEX',  'john.roe@example.com', 2)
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
