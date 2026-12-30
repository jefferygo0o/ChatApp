# Local Chat 15

The Android app connects to a local CPU-only llama.cpp router on 127.0.0.1:18088. Start it in Termux with `bash ~/lc8/start`. Leave Termux running. On older installations it falls back to Ollama Qwen3 text chat. Version 12 installs beside version 11 with separate history.

Auto picks LiquidAI for short requests and Qwen3 for deeper reasoning, analysis and research. Tap the header to override the text model. Deep selects Qwen3. Tap + for a photo. The bundled Latin OCR engine extracts text on device. LiquidAI calls readImage(path, instructions, userMessage) for every attachment. It writes task-specific inspection instructions; Qwen3-VL observes the image, and LiquidAI receives the tool result plus the original request to produce the answer or control. The path is an attachment reference, not an arbitrary phone file. The tool uses a schema-constrained function call and validates its arguments. Image turns skip search. All image requests use structured observations, visible text and uncertainty; if an important missing detail can be resolved, the reader makes at most one higher-resolution pass. LiquidAI receives both reads and separate on-device OCR. It chooses the response format based on the user request, including HTML/CSS/JS for implementation requests. Only explicit in-chat widget creation takes the constrained component path. Visual follow-ups reuse the current chat’s attachment until it expires. Image reading remains approximate; unclear details must be identified rather than guessed. The last image lives in memory only. Chat history can include replies quoting it. Reattach after restarting or replacing the image.

## Features

- Streaming Markdown, code and tables, copy, edit and regenerate.
- Multiple searchable conversations, saved locally; theme settings.
- Four thinking efforts (Instant, Quick, Balanced, Deep) via a slider. Instant sends think:false; other modes send think:true and use task-proportionate instructions, not a hard time cap. Deep allows a larger combined generation ceiling. Native monotonic timing tracks preparation, thinking, answer streaming and total duration; the live shimmer timer starts with an observed thinking chunk. Completed messages disclose timing and combined token statistics, never reasoning text. Think longer creates a separate Deep retry conversation so the original remains available. The selected default is persisted.
- GenUI auto/on/off controls. Qwen generates a fenced JSON component inside its ordinary response. A fixed, data-only registry renders cards, tables, choices, checklists, forms, calculators, sliders and bar charts. Forms, selections and calculated values are explicitly sent back into the conversation by the user; checklist and form states are stored locally. Arbitrary generated HTML, code, network requests and formulas are never executed.
- Composable workspaces: Qwen can build nested cards, columns, grids, linked controls, conditional content, metrics, tables, bar charts and action buttons. Widgets share declared state, and a bounded expression evaluator recalculates dependent values locally without asking Qwen again. Actions can reset, set or toggle local state, or explicitly submit selected values to chat. Existing single-component responses remain supported. No generated JavaScript, arbitrary network actions, or executable markup are permitted. Charts use model-provided or user-provided data; web evidence can be supplied by the automatic browser. Invalid model components show a safe fallback. A small local model may not always emit valid schemas.


## Termux setup

Install llama-cpp. In ~/lc8/models put the LiquidAI LFM2.5 1.2B Instruct Q4_K_M GGUF as liquid.gguf, Qwen3 1.7B as qwen.gguf and Qwen3-VL 2B Instruct as vision/vision.gguf with its matching vision/mmproj.gguf. Keep source files if using symbolic links. Save the following command as ~/lc8/start.

```sh
llama-server --models-dir ~/lc8/models --models-max 1 --host 127.0.0.1 --port 18088 -t 4 -c 4096 -np 1 -ngl 0 --no-mmproj-offload --no-ui --jinja
```

Other apps on the same device can reach the loopback server. Do not expose the server to the network. Download Local-Chat-15 from GitHub Actions. This is a debug APK.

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

## Workspace access (version 15)

Local models remain on the phone. For project tasks, the workspace uses Qwen to execute a bounded tool loop against the dedicated private [ChatApp-Workspace](https://github.com/jefferygo0o/ChatApp-Workspace). Connect from Settings using a fine-grained GitHub personal access token restricted to that repository: Contents read/write and Actions read/write (metadata read is automatic). Enter it only in the native credential dialog; it is Android Keystore encrypted, excluded from backups and never sent to the model. A connection checks repository identity and privacy; a token's write permissions are tested by actual authorised operations. Disconnect removes the local token; revoke it at GitHub if needed.

Before granting workspace access in a conversation, the user explicitly authorises editing and the fixed checks. Work has typed list/read/write/check tools, conversation-specific branches, optimistic SHA checks, small regular text files (up to 4,500 UTF-8 bytes), up to five writes and two runs per turn, and a bounded agent loop. Workspace code edits accept text requests for now; attached images still use the normal vision pipeline. Workspace permission never disables ordinary chat, web research, vision or GenUI. Explicit project tasks ask for permission automatically; website reviews are routed to the browser. Workflow dispatch targets the preconfigured workflow on main with the exact branch commit as input. There is no access to other repositories, hidden files or workflow changes and no auto-merge, deployment, arbitrary shell or external plugin connection. Code and test artifacts are stored remotely and may count toward GitHub Actions allowance. Click activity links to view changes, test steps, logs and artifacts on GitHub. A pending check can be checked again by asking in the same conversation with Work enabled. Stop prevents further tool calls; an already dispatched operation can still complete. Review actual activity and test results before manually merging. The app's inference quality and code length remain limited by the phone's local models. MCP plugins and broader workspace execution are planned, not implemented in this version.

### Verified work and real website previews

Version 14 moves Git revision resolution into the native tool layer. The model supplies only a path and content; an existing file must have been read and still match its observed revision. The app reads the actual committed file back before reporting it as written. Work's final status is formatted from native receipts, never the model's claimed outcome. A generic coding task can still use the typed tool loop. Direct requests to create a static website/landing page instead use a shorter, focused local HTML generation flow that saves `index.html` (up to 12,000 bytes), validates that it is a complete document with visible content and reads it back at the immutable revision. It does not update README as a substitute. Work checks are requested for the verified branch and pending/failed runs are not reported as success.

A preview action is provided only after validating the actual committed HTML. It opens a separate offline Android renderer with no JavaScript, network, file access, storage, or privileged app bridge. Use inline CSS and self-contained content. Forms do not submit, external resources are blocked and dynamic applications are not yet supported. If no page exists or the branch changes, the app explicitly refuses the preview and can fetch a new one. No public URL is generated or deployment performed. Retrying in a new conversation will create a separate branch. Version 15 installs separately from version 14, requiring the repository-restricted credential to be connected again.

## Local Chat 17 — local project runtime (experimental)

Local Chat now has a genuine on-device workspace in addition to the optional
GitHub workspace. The Android app keeps inference on the local llama.cpp router,
and a separate Python service stores projects and a durable task/event/change
journal using SQLite. No GitHub token or cloud build is needed for local work.

### Set up on Termux

Keep the existing llama.cpp router and media service. Install Python if needed
(`pkg install python`). Export the bundled runtime ZIP from Settings → Local workspace, or copy `termux/workspace_server.py`, `termux/mcp_runtime.py`, `termux/dev_preview.py` and
`termux/start-workspace.sh` from this repository into a private Termux folder
(e.g. `~/lc-workspace-service`). Start:

```sh
bash ~/lc-workspace-service/start-workspace.sh
```

Or run `python3 ~/lc-workspace-service/workspace_server.py` directly.
In another Termux session, obtain the generated token from
`~/lc-workspace/workspace.token`. Enter it only in the app's native
**Settings → Local workspace → Connect local runtime** credential dialog.
The server binds only to 127.0.0.1:18090 and all endpoints require the token.
Do not expose it to the internet or share its token.

Projects live under `~/lc-workspace/projects/<project-id>`; the database lives
at `~/lc-workspace/workspace.sqlite3`. Back up the directory privately. The app's
chat snapshots now use a private SQLite database, migrating existing WebView
history on first launch. The previous history is retained as a fallback.
**Settings → Saved preferences** stores optional user-managed facts and preferences
privately for future text chats. The model uses a conservative context estimate,
keeps the newest complete request, and reserves space for an answer. This is
not automatic semantic memory or a guarantee of full conversation recall.

### Using the workspace

Ask to build or edit a project; approve Work access. Local work is preferred
when connected. The existing GitHub workspace is still available explicitly
in Settings. Select an existing project in **Projects & tasks** to keep using
the same files across conversations. Jobs show plans, actual tool activity,
file lists, changed-file diffs and a preview where applicable. A job survives
the Android UI closing while Termux remains alive; a service restart marks
interrupted jobs paused. Resume or stop from the task view. A step checkpoint
pauses after 24 decisions and can be resumed; it is not an irreversible quota.

The local agent can list, search, read line ranges, create and patch files with
SHA-256 conflict checks, and run static HTML/Python/JavaScript validation.
Generated files are read back; old contents are retained in the change journal.
A separate, bridge-free preview renderer supports local HTML/CSS/JS and built
static output (dist/build/public). It blocks external network connections, form
submissions and privileged app access. It is not a public deployment or a
full backend request replay. User-approved Vite/Next development servers can also be started and stopped in Projects; the native preview streams GET responses through a fixed loopback proxy without exposing the runtime token. POST, WebSocket, external resources and public deployment are not supported. Manual editing of complete small text files uses the same revision-conflict and read-back checks.

Optional trusted code execution enables fixed recipes for npm install/build/test
and Python unittest. Node/npm must be installed separately; package downloads
may require internet. Each trusted task requires a native confirmation.
**Termux is not an OS sandbox:** build/test scripts can access its filesystem
and network. The default is read/write plus non-executing static checks; do not
approve untrusted code. The model can also propose a bounded development command as an argument array. It pauses until the user approves the exact command in the native dialog; no shell syntax or destructive Git operations are available. The command is not replayed automatically after a restart. No unrestricted shell, destructive file tools, external
plugin installation or auto-deployment is exposed to the model.

### Skills, local MCP and scheduled checks

User-installed skills are Markdown files in `~/lc-workspace/skills`. The model
can list and read their guidance; skills do not grant new permissions.

For advanced users, configure trusted local stdio MCP servers in the private
`~/lc-workspace/plugins.json` file. Each enabled entry has a user-chosen
`argv` array and `allowed_tools` array, for example (illustrative, not a bundled
server):

```json
{
  "my-local-tool": {
    "enabled": true,
    "argv": ["python3", "/data/data/com.termux/files/home/my_mcp/server.py"],
    "allowed_tools": ["read_summary"]
  }
}
```

Only install MCP servers you trust: they run with Termux permissions and may
use network or files according to their implementation. Local Chat discovers
advertised tool schemas from enabled servers and requires an explicit native
approval of the exact invocation and arguments before each tool call. It does
not auto-install servers, provide host filesystem/sampling capabilities, or
expose configured command lines to the model. No external service is connected
by default.

Projects can run deterministic static checks immediately or schedule them
hourly/daily from the local project view. Schedules are off by default, survive
runtime restarts, and only run while Termux is alive. They don't run model
inference or project scripts. A missed schedule catches up once; active jobs
take priority. Disable a schedule any time.

### Verification & remaining work

Runtime tests exercise an actual temporary filesystem, SQLite persistence,
authenticated HTTP requests, syntax checks, a real Python test subprocess,
revision conflicts, traversal rejection, cancellation and resume. Model outputs
are deterministic fixtures for these tests; actual on-device inference quality,
Android preview behaviour, device performance and installation require device
testing. The new model router supports text when one text model is missing;
vision requires LiquidAI and Qwen3-VL. Deep generation uses its intended limit.

This is the first local-first workspace increment, not a completed replacement
for all cloud capabilities. Unrestricted terminal sessions, full backend request replay and WebSocket previews,
remote Git clone/push, semantic memory retrieval, remote OAuth connectors,
arbitrary scheduled agent tasks, multi-device execution and advanced media
editing remain follow-up work. Existing browsing, media generation, GitHub
workspace and GenUI remain available. GenUI can also open local project views
or initiate a user-approved project check.

## Local Chat 19 — physical-device QA fixes

Phone QA verified cross-chat memory recall and exposed a repeated-planning
loop. The updated workspace runtime removes planning after the first plan,
checks for repeated actions, and prevents finishing explicit new HTML site
requests before a real index.html exists. It also strips transient
acknowledgement instructions from memory records. The Android update adds
explicit offline/memory routing, bounds the research planner, and displays
actual plan and verification receipts. These fixes require re-testing on the
physical device; passing fixture tests alone does not demonstrate real model
performance.

## Local Chat 18 — autonomous studio

Version 18 builds on the version 17 branch. Install the APK and extract its
updated `localchat-workspace-runtime.zip` over the **service code** directory
(e.g. `~/lc-workspace-service`), not the data directory `~/lc-workspace`.
Stop the old workspace server first, back up its private SQLite database and
projects, then restart the service. The version 18 schema is additive.
The ZIP also contains the updated, compatible `media_server.py`; only replace
the existing media service script after stopping it. Do not remove models.

### Automatic long-term memory

Settings → Long-term memory exposes all stored records, opt-out and individual
or full deletion. The runtime automatically captures qualifying explicit
user facts/preferences from text chat and scoped project receipts. It does not
store browser evidence, assistant output, image pixels or tool credentials as
personal memory. Credential-like text is rejected. The memory database stays
on the phone; deletion does not delete the original conversation.

For vector recall, configure the existing local llama.cpp router with a
compatible embedding model under one of the IDs `embedding`, `embed`,
`nomic-embed`, or `bge-small` and enable its local `/v1/embeddings` endpoint.
The app does not download a model. If no embedding model is available, a short
local LiquidAI/Qwen relevance pass selects memory IDs for semantic recall.
An explicitly labelled lexical fallback works if local inference is unavailable.
Older records are gradually embedded after a compatible model is installed.
Returned facts are context only, may be stale, and do not grant tool permissions.

### Autonomous development

The project agent now has a planner/action loop, independent advisory
changed-file reviewer (prefers Qwen, otherwise available local text model),
and a deterministic verification gate. Failed syntax checks or failed
requested test recipes are sent back into the repair loop. The same failing
check must pass; code execution and external tool approvals are unchanged.
Three unsuccessful finish/repair cycles pause for user review. After 48
decisions a checkpoint remains resumable. Review considers limited file
excerpts; it is not proof of correctness. The project view also provides a
manual argument-array terminal (exact approval and actual process receipts)
and development server logs; no interactive unrestricted shell is exposed.

### Interactive backend previews

Projects with Vite or Next.js `dev` scripts are detected automatically.
Other Node, Flask or Uvicorn/FastAPI projects may include a small
`localchat-preview.json` manifest:

```json
{"kind":"uvicorn","app":"app:app"}
```

For Flask use `{"kind":"flask","app":"app:app"}`; for a Node backend use
`{"kind":"node"}` with an npm `dev` script that reads the supplied HOST
and PORT environment variables and binds to 127.0.0.1. Install the
project dependencies beforehand, using approved commands. The private preview
origin supports HTTP forms and same-origin API GET/POST/PUT/PATCH/DELETE/
OPTIONS, cookies and WebSocket upgrades. It has an ephemeral authenticated
session, no Android bridge or workspace bearer token, and no public URL.
External resources, arbitrary hosts, file chooser, privileged device APIs,
large uploads, streaming SSE and service workers are restricted. Vite/Next
hot reload depends on the application respecting the proxied origin.
Development processes expire after 30 minutes. They are **not an OS sandbox**;
only run trusted code.

### Extension marketplace

Settings → Extensions includes inspectable bundled skills (web quality,
test repair, API design) and a real offline MCP text/JSON server. Installing
does not grant new permissions, and every MCP call still needs approval.
The marketplace does not download or execute arbitrary packages. Custom
stdio MCP servers and skills remain configurable in the private runtime
directory as in v17. The bundled catalogue is intentionally first-party;
third-party online listings, managed OAuth and remote MCP transport are not
included.

### Connect your laptop/server as a compute worker

Copy `remote_worker.py` from the runtime ZIP to your trusted computer
(Python 3, plus Node/npm for Node projects; ffprobe for video media).
Run it under a dedicated low-privilege account/container, not an account
with sensitive data. Example:

```sh
python3 remote_worker.py --port 18100 --recipes python_test npm_ci_build npm_ci_test
```

On Windows use `py -3 remote_worker.py ...`. The portable worker is
loopback-only. It writes a private token at `~/lc-worker/worker.token`.
Enable an SSH server on your computer or use an existing trusted SSH host;
in Termux open a private tunnel (replace the placeholder with your own
computer's SSH account/address, using verified SSH host keys):

```sh
ssh -N -L 18100:127.0.0.1:18100 user@your-computer
```

In Settings → Compute workers, register a name and local tunnel port
(18100–18199), then enter the worker token in the private native dialog.
The registry probes actual health/capabilities; no LAN scanning, public
listener, or API token in chat. Registered worker credentials are stored
in a 0600 private Termux configuration file. Remove a worker at any time.

The agent may propose remote builds/tests from its selected project.
Approval includes the exact worker, recipe, count, bytes and SHA-256 snapshot.
Changes to the snapshot or worker registration invalidate approval. Only bounded UTF-8 files are transferred;
hidden files, symlinks, credential-like files and known secret patterns are
excluded/rejected. The remote worker verifies every hash and executes in a
temporary directory, returning actual output/exit codes, not a remote commit.
`npm_ci_build` and `npm_ci_test` install dependencies from the lockfile with
lifecycle scripts disabled before the build/test. These recipes may need
network access to the configured npm registry. Build/test scripts run with
the worker's OS permissions. No automatic remote writeback or Git push.
On Windows cancellation terminates the command; child-process termination
is best effort (use an isolated worker account/container).

### Advanced image/video studio

Settings → Media studio lets you specify prompts, seed and local SD-Turbo steps
(512x512); local Wan remains a small five-frame preview. For higher-quality
images and video, a registered compute worker advertises administrator-supplied
ComfyUI API workflow profiles. Run ComfyUI **on the worker's loopback** at
8188 (or pass `--comfy-port`). Install appropriate models and nodes yourself;
no automatic download or provider substitution.

Create `~/lc-worker/workflows/<profile>.json` wrapping a working ComfyUI
**API-format** workflow exported from your installation:

```json
{
  "kind": "image",
  "title": "My installed high-quality image workflow",
  "output_node": "9",
  "workflow": {
    "1": {
      "class_type": "CLIPTextEncode",
      "inputs": {"text": "LC_PROMPT", "clip": ["2", 1]}
    }
  }
}
```

The above is a partial illustration, not a runnable graph. Supply the full
exported workflow, its actual save-output node ID, and exact placeholders
in inputs you want the studio to control: `LC_PROMPT`, `LC_NEGATIVE`,
`LC_SEED`, `LC_WIDTH`, `LC_HEIGHT`, `LC_STEPS`, `LC_FRAMES`.
For video set kind to `video` and choose a working MP4 output node. Supported
settings depend on your workflow and hardware. The worker submits the graph
to ComfyUI, polls history, retrieves the configured PNG/MP4 output, verifies
its real dimensions (ffprobe for video), and checksums the output; the app
verifies the returned hash before saving. Images up to 3 MiB and videos
up to 8 MiB are accepted to protect phone memory. Cancelling removes a pending
ComfyUI job; a running generation may finish on the worker. Remote rendering
requires native approval of the prompt/settings and never sends chat history
or project files. No models, GPU benchmark or generated media quality are
claimed verified until actual device/worker tests.

### Verification

Automated tests cover persistent/scope-aware memory and forgetting, vector
similarity and model rerank with fixtures, actual stdio MCP invocation,
self-repair + independent reviewer with deterministic model outputs, direct
terminal approval, real HTTP POST + WebSocket upgrade through the preview
gateway, exact snapshot approval and real delegated Python test execution,
and a ComfyUI-compatible mock HTTP service producing valid PNG and
ffprobe-validated MP4 fixture outputs. These verify the infrastructure, not
actual inference quality or a real diffusion workflow. Android UI regression,
unit tests, lint, signed APK and runtime ZIP checks run in CI. Full physical
S24 FE and user laptop/server tests are pending.
