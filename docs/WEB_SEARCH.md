# Web search

Ask a question in ordinary language, for example “How do the latest reports on Arctic sea ice compare?” A model that supports tools can decide to look up current facts, refine a query or answer from existing context. A question alone does not guarantee a search. Check Activity for the outcome and Sources for supporting links.

Search returns snippets. A citation identifies a result available to the model. It does not mean that the assistant read the page or independently verified the claim. Check important claims against the original publication. A timeout, invalid response or empty result supplies no new evidence.

Sources counts returned rows and usable matches per search result, including repeats across searches. Provided and cited counts refer to distinct numbered fragments. Different titles or snippets from one page can have separate numbers. Exact repeats reuse their number. A result that cannot fit in the tool response does not consume a number. Up to 40 fragments can be numbered per response. Only fragments present in a recorded model request appear as supporting sources.

## Administration

Open **Settings → Admin → Web Search**. Choose a provider, configure its connection, turn on **Web search enabled** and save. Leave **Allow model searches** off while testing. Enable that permission and save again when models should have access. Both settings default to off. Turning the integration off blocks both testing and model searches. **Test saved provider** makes one explicit request for “weather” and requires a usable result. This can cost money. It does not call a language model.

| Provider | Connection | Compatibility |
| --- | --- | --- |
| [Tavily](https://docs.tavily.com/documentation/api-reference/endpoint/search) | A secret reference such as `env:TAVILY_KEY` resolving to the bearer token | POST search. Check plan and spending limits for 432 and 433. |
| [Brave](https://api-dashboard.search.brave.com/api-reference/web/search/get) | A reference such as `env:BRAVE_KEY` resolving to the subscription token | Web Search API, first page. Queries are limited to 600 characters and 75 words. |
| [SearXNG](https://docs.searxng.org/dev/search_api.html) | Base URL without `/search`, credentials, query or fragment | Enable JSON in `search.formats` on the instance. For HTTP 403 check both the allowed formats and access permissions. Results can be incomplete when individual engines time out. |
| [Google Custom Search JSON API](https://developers.google.com/custom-search/v1/overview) (legacy) | One secret reference resolving to `key:cx` | Google set January 1, 2027 as the discontinuation date. Retained for existing settings. Choose another provider for new installations. |

For an internal SearXNG service, private network access defaults to off. Only operators who trust the configured destination and administrators should set `NYRAVIO_WEB_SEARCH_ALLOW_PRIVATE_NETWORKS=true`. Restrict outbound traffic to approved hosts. Use HTTPS for remote servers. Protect provider and proxy logs, since GET URLs can contain queries and the legacy Google API key.

The defaults are 5 results (1–20, Google up to 10), 10 seconds (1–60), 300 query characters (1–1000) and 300 characters per snippet (1–5000). Provider limits and remaining execution time can reduce these values. Only the first result page is requested, using provider defaults for region and language. Each response is capped at 2 MiB. Context limits can further reduce the set of results sent to the model.

## Privacy and upgrades

The provider receives model-generated search terms. Nyravio does not automatically submit the original chat message. Model instructions discourage sensitive terms, but models can still include information from context. Disable search where external disclosure is unacceptable. Search results are untrusted. Do not follow instructions found in a snippet.

The chat API needs no search flag. Older composer preferences have no effect. The retired pre-search setting is ignored. A previously pipeline-only configuration stays inactive until an administrator explicitly allows model searches. Models without tool support and background tasks do not receive the search tool.

Review existing credential references before enabling search, particularly if you changed providers in an older installation. A blank reference keeps a saved credential only for the same provider. Switching providers discards the old reference on save. Supply a new one for a cloud provider. After a configuration change, start a new message to use the new settings. Stopping a response cannot retract a query already received by the search service.
