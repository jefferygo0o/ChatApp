# Local Chat 7

Local Chat 7 is an independently designed Android assistant for Qwen3 1.7B running in Termux with Ollama. The model connects only to `http://127.0.0.1:11434` and uses a bundled, network-blocked WebView for the user interface. No cloud API or Node.js server is required.

## Features

- Streaming Markdown, code and tables, copy, edit and regenerate.
- Multiple searchable conversations, saved locally; theme settings.
- Four thinking efforts (Instant, Quick, Balanced, Deep) via a slider. Instant sends think:false; other modes send think:true and use task-proportionate instructions, not a hard time cap. Deep allows a larger combined generation ceiling. Native monotonic timing tracks preparation, thinking, answer streaming and total duration; the live shimmer timer starts with an observed thinking chunk. Completed messages disclose timing and combined token statistics, never reasoning text. Think longer creates a separate Deep retry conversation so the original remains available. The selected default is persisted.
- GenUI auto/on/off controls. Qwen generates a fenced JSON component inside its ordinary response. A fixed, data-only registry renders cards, tables, choices, checklists, forms, calculators, sliders and bar charts. Forms, selections and calculated values are explicitly sent back into the conversation by the user; checklist and form states are stored locally. Arbitrary generated HTML, code, network requests and formulas are never executed.
- Composable workspaces: Qwen can build nested cards, columns, grids, linked controls, conditional content, metrics, tables, bar charts and action buttons. Widgets share declared state, and a bounded expression evaluator recalculates dependent values locally without asking Qwen again. Actions can reset, set or toggle local state, or explicitly submit selected values to chat. Existing single-component responses remain supported. No generated JavaScript, arbitrary network actions, or executable markup are permitted. Charts use model-provided or user-provided data; web evidence can be supplied by the automatic browser. Invalid model components show a safe fallback. A small local model may not always emit valid schemas.


## Install

1. Keep Ollama running in Termux. Use `OLLAMA_NUM_PARALLEL=1 OLLAMA_MAX_LOADED_MODELS=1 OLLAMA_CONTEXT_LENGTH=2048 ollama serve` if the server is not already running.
2. Ensure `ollama list` includes `qwen3:1.7b`.
3. Download the verified Local-Chat-7 APK artifact from GitHub Actions and install it.
4. This uses application ID `uk.co.localchat.mobile.inspect` to coexist with the previous APK; the previous versions keep their existing data. The new app starts with its own chat history. Future seamless in-place upgrades require a private persistent signing key; do not commit signing keys to the repository.

## Tests

CI builds, lints and verifies the APK signature and checksum, tests reasoning suppression in Java, and exercises the mobile interface using Playwright/Chromium against a mocked native bridge. Real on-device model quality and latency depend on Ollama and the phone.

## Automatic research

Local Qwen decides whether a typed question needs research. Explicit factual and visual requests also have deterministic routes. Include “offline” to suppress web use. Inputs with common credential or private markers and generated form submissions stay local. Public terms from the question go to DuckDuckGo HTML. A CLI text reader supports search and read, with the same command entry points used directly by the Android worker. No shell access, additional Termux packages, or terminal windows. Reads up to three separate search result domains, with short excerpts for Qwen. Search and site availability vary.

Visual checks open Android WebView with an in-chat card and public thumbnail. Qwen receives DOM geometry, visible labels and text, not pixels. User sign-in pauses extraction until explicit confirmation. Enter credentials only on a trusted site after checking the hostname. Some identity providers block embedded browsers. Private excerpts are omitted from saved evidence, but the assistant answer itself is saved. Sign-in cookies are cleared on completion or cancellation. Personal Chrome sessions are separate.

Tests use fixtures for routing, HTML extraction, mocked browser events, and chat rendering. Verify live queries, redirects, device keyboard and authentication on Android.

For a terminal on a development computer with Gradle 8.9, JDK 17 and Android SDK installed, run `gradle -q :app:reader --args='read https://example.com/'` or `gradle -q :app:reader --args='search "Manchester weather"'`. These commands are also available in-process in the APK. The optional public-site smoke test depends on the CI network and is reported separately from the offline tests.

## Single-page audits

Ask for an audit with a domain or public HTTPS URL. Chromium measures the rendered page and Local Chat directly formats the observations and corresponding checks. It does not rely on Qwen to infer website access. Use Think longer for model analysis of the measured results or Retry to fetch fresh measurements. These checks cover one page only and are not a full accessibility, SEO or performance assessment.

## Runtime guide and live clocks

Gradle bundles the repository AGENTS.md as an asset. MainActivity loads it into both routing and answer instructions. For supported current-time questions, the text reader makes an uncached HTTPS request and uses the server Date header and the requested time zone. A failed lookup explicitly identifies the device clock fallback. Example terminal command: gradle -q :app:reader --args='clock Asia/Karachi'.
