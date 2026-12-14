// The six capability cards. Every claim exists in the backend today (docs/ui.md section 13.5,
// "Truth check"): do not add copy for a feature that is not built.
export interface Capability {
  id: string;
  title: string;
  text: string;
  action: string;
  prefill: string;
}

export const CAPABILITIES: readonly Capability[] = [
  {
    id: 'search',
    title: 'Search flights',
    text: 'Tell the assistant where and when you want to fly. It searches Oases flights and shows departure times, fare options and prices in AED.',
    action: 'Find a flight',
    prefill: 'Find flights from Dubai to London tomorrow',
  },
  {
    id: 'book',
    title: 'Book in two steps',
    text: 'The assistant shows a summary with the total price, then waits for your explicit yes before it books. Say no, or change anything, and nothing is booked.',
    action: 'Start a booking',
    prefill: 'I would like to book a flight.',
  },
  {
    id: 'manage',
    title: 'Manage your booking',
    text: "Look up a booking with its reference and contact email, or list your bookings with your email and a passenger's last name. To cancel, you first see your refund, and nothing is cancelled until you say yes.",
    action: 'Manage a booking',
    prefill: 'I would like to look at my booking.',
  },
  {
    id: 'status',
    title: 'Check a flight status',
    text: 'Ask whether a flight is on time, delayed or cancelled. You only need the flight number and the date; no booking is required.',
    action: 'Check a flight',
    prefill: 'What is the status of my flight?',
  },
  {
    id: 'policies',
    title: 'Get answers from our policies',
    text: 'Ask about baggage, fares, check-in, changes, refunds or special assistance. Answers come from our policy documents, and the sources are shown under each answer.',
    action: 'Ask about baggage',
    prefill: 'How many cabin bags can I bring?',
  },
  {
    id: 'support',
    title: 'Reach a person',
    text: 'If you would like a person, the assistant can create a support ticket for you. It shows you a short summary and asks before it sends it. The support team replies by email; nobody joins the chat.',
    action: 'Contact support',
    prefill: 'I need help from a person.',
  },
];
