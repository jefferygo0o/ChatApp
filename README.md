# Local Chat for Android

Local Chat is an installable Android app for the Qwen 3 1.7B model already running in Termux with Ollama. All model calls use the loopback endpoint `http://127.0.0.1:11434`. No Node.js server, cloud API, additional permissions besides INTERNET, or external runtime library is needed. The interface is included inside the APK, and conversations are stored in the app's local WebView storage.

## Use

1. Open Termux and start Ollama (one model, one request, 2048 context):
   ```sh
   OLLAMA_NUM_PARALLEL=1 OLLAMA_MAX_LOADED_MODELS=1 OLLAMA_CONTEXT_LENGTH=2048 ollama serve
   ```
2. Ensure `ollama list` includes `qwen3:1.7b`.
3. Download the Local-Chat-Android artifact from a successful Build Local Chat APK Actions run, extract it, and install Local-Chat.apk. Android may ask for permission to install from the source you use.
4. Open Local Chat from the launcher.

The Actions workflow produces a debug-signed APK for private use. Independent CI builds may have different debug-signing keys; for seamless updates, provision a stable release signing key privately (do not commit it). No chat data is sent to GitHub. Termux must remain active in the background.
