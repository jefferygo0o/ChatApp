# Local Chat 5

Local Chat 5 is an independently designed Android assistant for Qwen3 1.7B running in Termux with Ollama. The model connects only to `http://127.0.0.1:11434` and uses a bundled, network-blocked WebView for the user interface. No cloud API or Node.js server is required.

## Features

- Streaming Markdown, code and tables, copy, edit and regenerate.
- Multiple searchable conversations, saved locally; theme settings.
- Four thinking efforts (Instant, Quick, Balanced, Deep) via a slider. Instant sends think:false; other modes send think:true and use task-proportionate instructions, not a hard time cap. Deep allows a larger combined generation ceiling. Native monotonic timing tracks preparation, thinking, answer streaming and total duration; the live shimmer timer starts with an observed thinking chunk. Completed messages disclose timing and combined token statistics, never reasoning text. Think longer creates a separate Deep retry conversation so the original remains available. The selected default is persisted.
- GenUI auto/on/off controls. Qwen generates a fenced JSON component inside its ordinary response. A fixed, data-only registry renders cards, tables, choices, checklists, forms, calculators, sliders and bar charts. Forms, selections and calculated values are explicitly sent back into the conversation by the user; checklist and form states are stored locally. Arbitrary generated HTML, code, network requests and formulas are never executed.
- Composable workspaces: Qwen can build nested cards, columns, grids, linked controls, conditional content, metrics, tables, bar charts and action buttons. Widgets share declared state, and a bounded expression evaluator recalculates dependent values locally without asking Qwen again. Actions can reset, set or toggle local state, or explicitly submit selected values to chat. Existing single-component responses remain supported. No generated JavaScript, arbitrary network actions, or executable markup are permitted. Charts use model-provided or user-provided data; web evidence can be supplied by the opt-in browser. Invalid model components show a safe fallback. A small local model may not always emit valid schemas.

- Opt-in Web mode for the next question: if it contains a HTTPS URL, attempt that page; otherwise send the question (up to 500 characters) to DuckDuckGo HTML search. The app displays a separate Chromium WebView and a local, short, non-thinking Ollama request selects one returned link. The final model request uses bounded page excerpts as untrusted evidence. The native renderer has no app bridge, disables cookies, downloads, permission requests, file/content access, form POST navigation, and restricts requests to public HTTPS destinations using URL and DNS checks. It does not access installed Chrome or its login sessions; does not autonomously click forms or make purchases; does not guarantee all sites render, or that the model selects/understands the best link. Sources actually opened are saved locally. Browser access and actual site rendering require real-device validation; the UI tests mock the native bridge.

## Install

1. Keep Ollama running in Termux. Use `OLLAMA_NUM_PARALLEL=1 OLLAMA_MAX_LOADED_MODELS=1 OLLAMA_CONTEXT_LENGTH=2048 ollama serve` if the server is not already running.
2. Ensure `ollama list` includes `qwen3:1.7b`.
3. Download the verified Local-Chat-5 APK artifact from GitHub Actions and install it.
4. This uses application ID `uk.co.localchat.mobile.effort` to coexist with the previous APK; the previous versions keep their existing data. The new app starts with its own chat history. Future seamless in-place upgrades require a private persistent signing key; do not commit signing keys to the repository.

## Tests

CI builds, lints and verifies the APK signature and checksum, tests reasoning suppression in Java, and exercises the mobile interface using Playwright/Chromium against a mocked native bridge. Real on-device model quality and latency depend on Ollama and the phone.
