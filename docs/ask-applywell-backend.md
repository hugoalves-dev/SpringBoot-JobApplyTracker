# Ask ApplyWell backend

The authenticated endpoint is `POST /api/v1/assistant/chat` and produces
`text/event-stream`. A POST SSE stream is intentional: the browser client should use
`fetch()` and consume its `ReadableStream`; native `EventSource` cannot send a JSON body.

Events:

- `token`: `{"content":"..."}`
- `complete`: `{"sources":["APPLICATION_STATS"]}`
- `error`: `{"code":"...","message":"..."}`, a sanitized failure. Codes: `RATE_LIMITED`,
  `PROVIDER_UNAVAILABLE`, `RESPONSE_INCOMPLETE` (a tool call was still truncated after the retry),
  `TIMEOUT` (`app.assistant.stream-timeout` elapsed).

Every stream ends with exactly one `complete` or `error` event. Clients must treat a stream that
closes without either as a failure.

## Truncated tool calls

When the model hits its output-token limit mid tool call (`finish_reason=length`), Spring AI
assembles arguments that are not valid JSON. Left alone, it reports the parse failure back to
the model as a tool error and the model repeats the same oversized call until the stream times
out (issue #114). `ValidatingToolCallback` refuses any tool call whose arguments are not one
complete JSON object, so partial JSON is never executed. Because every tool is read-only, the
service then retries **once**, before any token reached the client, with
`app.assistant.retry-max-output-tokens` and the conversation memory restored to its pre-request
snapshot so the question is not stored twice. A second truncation ends the stream with
`RESPONSE_INCOMPLETE`. The whole request, retry included, shares one `stream-timeout` deadline.

Each request logs one `event=ASSISTANT_CHAT_FINISHED` line with `requestId`, `traceId`, result,
error code, model, finish reason, prompt/completion tokens, duration, retries, tool calls, sources
and the failed tool. Message text, tool arguments and tool results are never logged. Final answers
cut off by the limit increment `assistant.responses.truncated`.

| Variable | Default | Notes |
|---|---|---|
| `APP_ASSISTANT_MAX_OUTPUT_TOKENS` | `4096` | 1024 truncated tool calls in production. |
| `APP_ASSISTANT_RETRY_MAX_OUTPUT_TOKENS` | `8192` | Used only by the single retry. |
| `APP_ASSISTANT_STREAM_TIMEOUT` | `60s` | Total deadline, then `TIMEOUT`. |
| `APP_ASSISTANT_TIME_ZONE` | `America/Sao_Paulo` | "Today" for the model and relative periods. |

## Aggregation

`aggregateApplications` answers rankings and counts ("which company ghosted me the most this
year?") with one `GROUP BY` instead of shipping individual records to the model. It groups by
`ORGANIZATION`, `STATUS` or both, counts `DISTINCT` applications, ranks with `DENSE_RANK` (equal
ranks are ties) and caps groups at `max-search-results`. Organizations are grouped (labelled with their most common spelling)
case- and whitespace-insensitively. Status values stored as enum codes, display names or the
legacy `Rejected` collapse into one canonical status.

Semantics: status is the **current** status, and periods filter on `application_date`.
ApplyWell does not record when a status changed, so "ghosted this year" means "applied this year
and currently Ghosting". Relative periods (`THIS_YEAR`, `LAST_30_DAYS`, ...) resolve in
`APP_ASSISTANT_TIME_ZONE`; explicit bounds win. Archived applications are included unless
`archived` is set. The result states the period, date basis, status basis, totals, ties and
whether the limit cut a tie.

Per-user daily quota, rate limit, single in-flight generation and global provider limits are
enforced before the provider is called. Rejections return HTTP 429 before the stream opens.
`GET /api/v1/assistant/usage` returns the caller's daily usage. See
[assistant-quota.md](assistant-quota.md).

Search can combine full-text and pgvector similarity, and `matchApplicationsToProfile` ranks
applications against the user's profile documents. Both are opt-in; see
[semantic-search.md](semantic-search.md).

Enable with `APP_ASSISTANT_ENABLED=true`, set `OPENAI_API_KEY`, and optionally set
`OPENAI_CHAT_MODEL`. The feature is disabled by default. Every tool is read-only and binds
the user ID captured from the authenticated request; the model never receives a user ID.

MariaDB FULLTEXT handles ordinary terms. The bounded LIKE fallback is used only for explicitly
recognized short technology tokens (`Go`, `AI`, `C#`, `C++`, and `.NET`) and remains
user-scoped, filtered, escaped, ordered, and capped. Redis, RabbitMQ, embeddings, persistent
chat memory, model routing, and mutation tools remain outside this MVP.
