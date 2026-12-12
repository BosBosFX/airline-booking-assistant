// Pure Server-Sent Events parser, restricted to what the server sends (docs/ui.md section 4).
// No I/O: the caller feeds it decoded text and gets the events that are complete so far.

export interface SseEvent {
  event: string;
  data: string;
}

export class SseParser {
  // The last, incomplete line: a network chunk can end in the middle of a line.
  private buffer = '';
  private eventName = '';
  private dataLines: string[] = [];

  push(text: string): SseEvent[] {
    this.buffer += text;
    const lines = this.buffer.split('\n');
    this.buffer = lines.pop() ?? '';

    const events: SseEvent[] = [];
    for (const rawLine of lines) {
      const line = rawLine.endsWith('\r') ? rawLine.slice(0, -1) : rawLine;
      const event = this.readLine(line);
      if (event) events.push(event);
    }
    return events;
  }

  private readLine(line: string): SseEvent | null {
    if (line === '') return this.dispatch();
    if (line.startsWith(':')) return null; // comment

    const colon = line.indexOf(':');
    const field = colon === -1 ? line : line.slice(0, colon);
    let value = colon === -1 ? '' : line.slice(colon + 1);
    // Exactly one leading space belongs to the format; any further space is part of the data,
    // so "data:  up to" must come out as " up to".
    if (value.startsWith(' ')) value = value.slice(1);

    if (field === 'event') this.eventName = value;
    else if (field === 'data') this.dataLines.push(value);
    // id, retry and unknown fields are ignored.
    return null;
  }

  private dispatch(): SseEvent | null {
    const data = this.dataLines.join('\n');
    const name = this.eventName;
    this.eventName = '';
    this.dataLines = [];
    if (data === '' && name === '') return null;
    return { event: name === '' ? 'message' : name, data };
  }
}
