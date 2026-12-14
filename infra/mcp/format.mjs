// Small helper for the MCP Makefile targets and smoke.sh: reads text on stdin, prints a readable
// form. Plain Node, no dependencies (Node is already required to run the Inspector).
//
//   names   stdin = Inspector `tools/list` JSON      -> one tool name per line
//   result  stdin = Inspector `tools/call` JSON      -> pretty JSON of the tool result
//   body    stdin = Inspector `tools/call` JSON      -> the tool result as one compact JSON line
//   logs    stdin = booking-mcp-server container log -> one line per tool call
//
// When the tool answered with isError, the error JSON is still printed. `body` then exits 1, so a
// script can tell a tool error from a result.
import { createInterface } from "node:readline";

const mode = process.argv[2];

// A failed Inspector call leaves stdin empty: say so in one line instead of a stack trace.
async function readJson() {
  let text = "";
  for await (const chunk of process.stdin) text += chunk;
  try {
    return JSON.parse(text);
  } catch {
    console.error("no JSON from the Inspector CLI (see its message above)");
    process.exit(1);
  }
}

// The tool result is a JSON string inside content[0].text. Fall back to the raw text if it is not JSON.
function toolBody(call) {
  const text = call.content?.[0]?.text ?? "";
  try {
    return JSON.parse(text);
  } catch {
    return text;
  }
}

if (mode === "names") {
  const list = await readJson();
  for (const tool of list.tools) console.log(tool.name);
} else if (mode === "result" || mode === "body") {
  const call = await readJson();
  const body = toolBody(call);
  console.log(mode === "result" ? JSON.stringify(body, null, 2) : JSON.stringify(body));
  if (call.isError && mode === "body") process.exitCode = 1;
} else if (mode === "logs") {
  // Lines that are not JSON (startup banner) or not from ToolExecutor are skipped.
  const row = (...cols) => cols.map((c, i) => String(c).padEnd([20, 24, 26, 11, 0][i])).join(" ");
  console.log(row("time", "tool", "outcome", "durationMs", "traceId"));
  for await (const line of createInterface({ input: process.stdin })) {
    let entry;
    try {
      entry = JSON.parse(line);
    } catch {
      continue;
    }
    if (!entry.log?.logger?.endsWith(".ToolExecutor")) continue;
    const m = /tool=(\S+) outcome=(\S+) durationMs=(\d+)/.exec(entry.message ?? "");
    if (!m) continue;
    console.log(row(entry["@timestamp"].slice(0, 19) + "Z", m[1], m[2], m[3], entry.traceId ?? "-"));
  }
} else {
  console.error("usage: format.mjs names|result|body|logs  (reads stdin)");
  process.exit(2);
}
