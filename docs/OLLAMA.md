# Connect Ollama

Use an existing Ollama installation with a text generation model already
installed. The Nyravio backend must be able to reach the server. In Docker,
localhost refers to the application container. Use a reachable service name
on a private network, for example `http://ollama:11434`. Restrict access to
trusted clients. Do not expose an unauthenticated Ollama port to the Internet.

## Connect and check

1. In setup choose **Local (Ollama)**, or open **Settings → Admin → LLM
   Providers → Add provider** and select **Local**.
2. Enter the server root and a connection name such as **Office GPU**.
   Leave credentials empty only on a trusted local endpoint that permits it.
   Save the connection.
3. Choose **Test connection** and review the individual checks. A successful
   metadata response does not establish generation support.

## Register a chat model

1. In the wizard or **Model Management → Add model**, select the connection.
   Check **Ollama native API** and choose **Browse models**. Select an
   installed model including its tag. Discovery does not pull or run models.
   Leave the checkbox clear for an OpenAI-compatible gateway serving
   `/v1/models`. If browsing is unavailable, enter the exact model ID manually.
2. Review the detected limit and the running context. A model can support
   32,768 tokens while running with only 4,096. If the server reports a
   running context, **Use running context** copies that snapshot into the
   draft. Otherwise check the server configuration and enter a conservative
   value. Select **Inherit global limit** only if you have verified that the
   global limit fits. When you switch models, check any manually entered
   limits again. Detected limits are cleared on a change of model or connection.
3. Choose an output limit and review the input budget. A 4,096-token effective
   window with a 512-token reserve leaves 3,584 tokens for instructions,
   tools, history and new input. Check capabilities independently before
   enabling them. Use a separate registration for each routing choice.
4. Give the registration a distinct display name, confirm visibility and
   save. Select the model in a new chat and send a short message. Check the
   response and the selected registration. The wizard sets a personal
   default. Background tasks have their own model selection.

## Streaming token counts

In **Model Management**, edit the registration and open **Provider → Advanced
request options → Compatibility**. Enable **Request streaming usage** if
the endpoint supports [Ollama's OpenAI-compatible streaming options](https://docs.ollama.com/api/openai-compatibility).
This sends `stream_options.include_usage` on streamed chat requests. The
option is off by default because some local gateways reject unknown fields.
Native model discovery does not enable it.

Check the usage panel after a short response. A server may omit all or
part of the counts. Missing counts remain unknown. Nyravio does not repeat
the generation to collect statistics. Disable the option if the endpoint
rejects the field.

## Chat and Canvas

For a small context window, start with a single chart, a short diagram
or a small interactive component. Ask for visuals directly in the message
when they support an explanation. Ask for a separate Canvas when you need
a reusable result. Without skill discovery, interactive chats that support
inline visuals receive a short format guide when space permits. Selecting
an existing artifact prioritizes guidance for its format. Under hard
compression without skill discovery, edits retain the compact format
instructions and omit optional design details when no skill is active.

A 4,096-token window with automatic sizing and a registered output ceiling
of 1,024 allows up to 1,024 output tokens. A long result can still stop
at that limit. Increasing the registration alone cannot expand the running
model's context.

If a Mermaid preview fails, copy or edit the source, choose **Ask to fix
diagram** to prepare a message for review, or **Browse earlier versions**
when available. Opening a version does not overwrite the latest source.

## Troubleshooting

- A timeout can indicate an unreachable server. Check networking from the
  application container. A connection with a versioned path may need a
  separate root connection for native Ollama metadata.
- An empty catalogue can mean that no installed model is allowed on the
  connection. Review the model allowlist and exact tags.
- Embedding-only models cannot answer chat requests. Select a text model.
- Changing the running context on Ollama does not update existing
  registrations. Review the configured limits after server changes.
