# Booking rules

Oases Airlines (OX) is a fictional airline used in a demo. These rules are invented for the demo and describe what the booking assistant can do.

## Booking steps

A booking is made in two steps. First the assistant prepares the booking and shows a summary with the flight, the times, the fare, the passengers and the total price. Then the passenger answers yes, and only then is the booking confirmed and a booking reference is given. Nothing is booked before the passenger says yes.

## Offer validity

A prepared booking offer is valid for 10 minutes. If the passenger says yes after that time, the offer has expired and the assistant prepares it again with a new summary.

## Passengers per booking

One booking can have 1 to 6 passengers. All passengers in one booking travel on the same flight and the same fare class. For more than 6 passengers, make several bookings.

## Booking cutoff

A flight can be booked until 2 hours before departure. Flights that are cancelled, that have departed, or that leave in less than 2 hours cannot be booked.

## Information needed

To book, the assistant needs the origin and destination airports, the date, the first and last name of every passenger, a contact email and the fare class. The booking reference and the contact email are needed again later to look up or cancel the booking.

## Where Oases Airlines flies

Oases Airlines flies from its hub in Dubai (DXB) to London Heathrow (LHR), Paris Charles de Gaulle (CDG), Frankfurt (FRA), Cairo (CAI), Riyadh (RUH), Mumbai (BOM), Delhi (DEL), Bangkok (BKK), Singapore (SIN), Sydney (SYD), New York JFK (JFK) and Johannesburg (JNB), and back. Every flight starts or ends in Dubai, so there is no direct flight between two other cities, for example London and Mumbai. A trip like that is two separate bookings, one to Dubai and one from Dubai, and the assistant does not check the time between them. If an airport is not served, the assistant says so and lists the airports that are served.
