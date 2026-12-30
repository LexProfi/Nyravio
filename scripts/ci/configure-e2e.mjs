// SPDX-License-Identifier: Apache-2.0
// Provision a fresh stack using its real setup and administration APIs.
const headers = {
  "Content-Type": "application/json",
  "X-Setup-Token": process.env.NYRAVIO_SETUP_TOKEN,
};
async function write(path, data, method = "POST") {
  const res = await fetch(process.env.PRODUCTION_URL + "/api/" + path, {
    method,
    signal: AbortSignal.timeout(15000),
    headers,
    body: JSON.stringify(data),
  });
  if (!res.ok) throw new Error(`${path} returned ${res.status}`);
  return res.json();
}
const admin = await write("setup", {
  displayName: "Test admin",
  email: "admin@nyravio.test",
  password: process.env.TEST_PASSWORD,
});
delete headers["X-Setup-Token"];
headers.Authorization = "Bearer " + admin.accessToken;
headers["X-CSRF-Token"] = admin.csrfToken;
const { connectionIndex } = await write("admin/llm-providers", {
  providerType: "LOCAL",
  baseUrl: "http://provider:11434",
  authStrategy: "NONE",
  enabled: true,
});
const { id } = await write("models", {
  displayName: "Browser model",
  baseModelId: "test-model",
  providerConnectionId: String(connectionIndex),
  visibility: "TENANT_WIDE",
  capabilities: "TEXT_INPUT,TEXT_OUTPUT,STREAMING",
});
await write("models/" + id + "/default");
await write(
  "admin/config/background-tasks",
  {
    expectedVersion: "absent",
    value: {
      autoTitlingEnabled: false,
      followUpSuggestionsEnabled: false,
      autocompleteEnabled: false,
    },
  },
  "PUT",
);
