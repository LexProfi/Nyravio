// SPDX-License-Identifier: Apache-2.0
// A single disposable test deployment owns this server. Only the latest user
// message selects a script, so history and retries can be inspected independently.
import { createServer } from "node:http";

const model = "test-model";
let attempts = 0;
const scripts = new Map();

function complete(res, body) {
  attempts++;
  const model = body.model;
  const messages = body.messages;
  const prompt = messages.findLast((m) => m.role === "user").content;
  // For a file-only turn the attachment immediately precedes the server placeholder.
  const source = prompt === "[Attached files]" ? messages.at(-2)?.content : prompt;
  const id = JSON.stringify(source ?? "").match(/case[a-f0-9]{16}/)?.[0];
  const plan = scripts.get(id);
  if (!["test-model", "task-model"].includes(model)) return res.writeHead(404).end();
  const step = plan?.steps.shift();
  if (!step) return res.writeHead(400).end();
  const call = { model, messages, tools: (body.tools ?? []).map((t) => t.function.name), state: "open" };
  call.hasLegacyMetadata = JSON.stringify(body).includes("legacy_metadata_sentinel");
  plan.calls.push(call);
  const timer = setTimeout(() => {
    call.state = "expired";
    res.destroy();
  }, 30000);
  res.once("close", () => {
    clearTimeout(timer);
    plan.release = undefined;
    if (call.state === "open")
      call.state = res.writableFinished ? "finished" : "disconnected";
  });
  if (step.status)
    return res
      .writeHead(step.status)
      .end('{"error":{"message":"Test unavailable"}}');
  const choice = { role: "assistant", content: step.text };
  if (!body.stream)
    return res.end(
      JSON.stringify({
        model,
        choices: [{ index: 0, message: choice, finish_reason: "stop" }],
      }),
    );
  const chunk = (delta, finish_reason = null) =>
    res.write(
      `data: ${JSON.stringify({
        id: "test-" + id,
        object: "chat.completion.chunk",
        model,
        choices: [{ index: 0, delta, finish_reason }],
      })}\n\n`,
    );
  function finish() {
    if (step.disconnect) return res.destroy();
    if (step.skill) {
      chunk({ tool_calls: [{
        index: 0, type: "function", id: "skill-" + plan.calls.length,
        function: { name: "read_skill", arguments: JSON.stringify({ name: step.skill }) },
      }] });
      chunk({}, "tool_calls");
      return res.end("data: [DONE]\n\n");
    }
    for (const content of step.text.match(/[^]{1,32768}/gu) ?? [""]) chunk({ content });
    chunk({}, "stop");
    res.end("data: [DONE]\n\n");
  }
  function start() {
    res.writeHead(200, { "Content-Type": "text/event-stream" });
    chunk({ role: "assistant", content: step.first ?? "" });
    if (step.hold === "stream") plan.release = finish;
    else finish();
  }
  if (step.hold === "before") plan.release = start;
  else start();
}

createServer(async (req, res) => {
  res.setHeader("Content-Type", "application/json");
  try {
    req.setEncoding("utf8");
    let raw = "";
    for await (const part of req) {
      raw += part;
      if (raw.length > 1048576) return res.writeHead(413).end();
    }
    if (req.url === "/attempts") return res.end(JSON.stringify(attempts));
    if (req.url === "/v1/models")
      return res.end(
        JSON.stringify({
          object: "list",
          data: [{ id: model, object: "model" }],
        }),
      );
    if (req.method === "POST" && req.url === "/v1/chat/completions")
      return complete(res, JSON.parse(raw));
    const id = req.url.match(/^\/cases\/(case[a-f0-9]{16})$/)?.[1];
    if (!id) return res.writeHead(404).end();
    if (req.method === "PUT") {
      if (scripts.has(id) || scripts.size >= 128)
        return res.writeHead(409).end();
      scripts.set(id, { steps: JSON.parse(raw), calls: [] });
    }
    const plan = scripts.get(id);
    if (!plan) return res.writeHead(404).end();
    if (req.method === "POST") {
      if (!plan.release) return res.writeHead(409).end();
      const release = plan.release;
      plan.release = undefined;
      release();
    }
    res.end(JSON.stringify(plan.calls));
  } catch {
    res.writeHead(400).end();
  }
}).listen(11434);
