# Image generation

Use a chat model with tool calling. Ask for an illustration or photo in ordinary language. Include the desired number, orientation and any exact lettering. For diagrams, charts, HTML or SVG, ask for that format explicitly. The assistant chooses tools. Model decisions can be wrong, so leave generation disabled when external processing or potential charges are unacceptable.

## Setup

1. Register an OpenAI-compatible or local connection in the provider catalogue. Configure its base URL, authentication, allowed model IDs and timeouts. Use HTTPS for cloud credentials. A working chat endpoint alone does not imply image support.
2. In **Settings → Admin → Image Generation**, select the connection and verify the displayed destination. A base URL with or without a final `/v1` reaches `POST /v1/images/generations`. The connection index and base URL must still match at execution. Re-select after changing the destination.
3. Choose an image model or enter its ID. Discovery reads model IDs only. Neither discovery nor saving sends an image prompt. Verify compatibility with the operator before enabling a custom endpoint.
4. Review quotas, allowed sizes, output and safety settings. Enable generation and save. An actual request may send the model-written prompt, including details from the conversation, to that provider and incur charges. No extra prompt rewriting request runs during generation. A word blocklist is a limited safeguard.
5. To upgrade an old configuration, explicitly select a connection and model, replace obsolete sizes and quality settings, and save. Legacy settings without a binding cannot send prompts. Reset restores disabled defaults.

## Compatibility

The OpenAI adapter supports `gpt-image-2.6-flare`, `gpt-image-2.6-sunburst`, `gpt-image-2.5-flare`, `gpt-image-2.5-sunburst` and the two dated 2.5 snapshots from September 8, 2026. OpenAI schedules retirement of `gpt-image-2` and `gpt-image-2-2026-04-21` for February 10, 2027. Select a replacement explicitly before retirement. DALL·E 2 and 3 and retired GPT Image 1 models are unavailable on OpenAI. See [model lifecycle](https://developers.openai.com/api/docs/deprecations/) and the [Images API](https://developers.openai.com/api/reference/resources/images/methods/generate/).

The supported subset uses prompts up to 32,000 UTF-16 units, 1–10 images, 1024×1024, 1024×1536 or 1536×1024, quality auto, low, medium or high, plus xhigh and max for 2.5 and 2.6. The administrator can narrow the count and sizes. Compatible servers must accept the same parameters and return inline PNG or JPEG through `data[].b64_json` at the requested dimensions. No style, background override, response URL download, WebP generation or transparent background control is provided. The encoded response is limited to 16 MiB, each decoded file to 8 MiB and the binary batch to strictly less than 12 MiB. Base64 expands each three bytes to four characters and the JSON envelope shares the wire budget. A count setting is a ceiling, not a guarantee that the batch will fit. The server never splits a batch into extra calls. Use smaller batches for detailed images. Tool and provider deadlines may shorten the configured timeout.

## Results and recovery

Hover over an image or focus it with the keyboard to download, open the viewer or use **More actions**. On a touch screen, tap an image to access these controls in the viewer. Use the arrow keys to move between ready images, drag while zoomed in, select the percentage to reset zoom and press Escape to close. **Retry download** only fetches the stored file.

**Image details** shows the selected image’s stored generator prompt and, when supplied, the provider revision separately. The model may have transformed your original message before calling the generator. Older images may lack a model or prompt. **Edit prompt** appends the generator prompt to the draft. **Regenerate** asks for confirmation before sending a new chat message using current settings. The assistant chooses whether to call the tool again. The result may differ.

Confirming **Delete image** removes only that stored image. The conversation and its text remain. Migration V108 records removal identifiers until the conversation is deleted so authorized history views can distinguish removal from a download failure. Previously deleted files have no such marker. Existing downloads are unaffected. File access requires the owner, tenant, conversation and applicable project and source permissions. Keep the database and uploads directory together when backing up and restoring. Shared links and text exports are not a substitute for downloading the images.

The rolling hourly user and 24-hour tenant limits count images. Zero disables that limit. A dispatch reserves its requested count. Confirmed partial delivery counts the number of entries returned, including any rejected during local validation. Valid siblings remain available. An explicit provider refusal releases the reservation. On a disconnect, invalid response or crash the reservation may remain until the window expires. Stop cannot guarantee provider cancellation. Check the provider before retrying. A new request may incur another charge. Deletion does not restore quota. Reported token counts belong to the image call and do not determine an exact invoice.
