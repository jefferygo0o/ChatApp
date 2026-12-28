# Local Chat Studio

Local Chat Studio is an independently designed Android assistant for Qwen3 1.7B running in Termux with Ollama. The native app connects only to `http://127.0.0.1:11434` and uses a bundled, network-blocked WebView for the user interface. No cloud API or Node.js server is required.

## Features

- Streaming Markdown, code and tables, copy, edit and regenerate.
- Multiple searchable conversations, saved locally; theme settings.
- Thinking is enabled: the native bridge discards Ollama's separate reasoning stream and filters legacy reasoning tags. The interface shows a shimmer until final answer text begins.
- GenUI auto/on/off controls. Qwen generates a fenced JSON component inside its ordinary response. A fixed, data-only registry renders cards, tables, choices, checklists, forms, calculators, sliders and bar charts. Forms, selections and calculated values are explicitly sent back into the conversation by the user; checklist and form states are stored locally. Arbitrary generated HTML, code, network requests and formulas are never executed.
- Composable workspaces: Qwen can build nested cards, columns, grids, linked controls, conditional content, metrics, tables, bar charts and action buttons. Widgets share declared state, and a bounded expression evaluator recalculates dependent values locally without asking Qwen again. Actions can reset, set or toggle local state, or explicitly submit selected values to chat. Existing single-component responses remain supported. No generated JavaScript, arbitrary network actions, or executable markup are permitted. Charts use model-provided or user-provided data; there is no live web data tool. Invalid model components show a safe fallback. A small local model may not always emit valid schemas.

## Install

1. Keep Ollama running in Termux. Use `OLLAMA_NUM_PARALLEL=1 OLLAMA_MAX_LOADED_MODELS=1 OLLAMA_CONTEXT_LENGTH=2048 ollama serve` if the server is not already running.
2. Ensure `ollama list` includes `qwen3:1.7b`.
3. Download the verified Local-Chat-Studio APK artifact from GitHub Actions and install it.
4. This uses application ID `uk.co.localchat.mobile.studio` to coexist with the previous APK; the previous versions keep their existing data. The new app starts with its own chat history. Future seamless in-place upgrades require a private persistent signing key; do not commit signing keys to the repository.

## Tests

CI builds, lints and verifies the APK signature and checksum, tests reasoning suppression in Java, and exercises the mobile interface using Playwright/Chromium against a mocked native bridge. Real on-device model quality and latency depend on Ollama and the phone.
