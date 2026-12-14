# ForgeMate OpenAI integration (BYOK)

ForgeMate now routes the official `https://api.openai.com/v1` provider through the native OpenAI Responses API. All other configured providers continue to use the existing OpenAI-compatible Chat Completions transport. The existing `AgentRunner`, tool registry, workspace engines, Git/GitHub bridges, Compose chat UI, and encrypted provider profile store are retained.

## Setup

1. Open ForgeMate → Settings → AI Providers.
2. Add the **OpenAI** preset.
3. Paste an OpenAI API key created at https://platform.openai.com/api-keys.
4. Use **Fetch available models** and add a model enabled for your API project. `gpt-4o-mini` remains the preset fallback; the discovered list is the preferred way to select currently available models.
5. Save the provider, select one of its models, and start a chat.

API usage and billing are separate from a ChatGPT subscription. Configure API billing and usage limits in the OpenAI Platform.

## Transport behavior

- Official OpenAI host (`api.openai.com`): `POST /responses`, streaming semantic SSE events, `max_output_tokens`, Responses function tools, and `previous_response_id` chaining during an agent run.
- Other providers (Gemini OpenAI shim, OpenRouter, DeepSeek, Groq, Ollama, LM Studio, and custom compatible endpoints): existing `POST /chat/completions` transport.
- The Responses transport adapts text, reasoning deltas, function-call argument deltas, completion and failure events into ForgeMate's existing internal stream model. No chat UI rewrite is required.
- Conversation response IDs are held in memory by the OpenAI transport for the lifetime of one `AgentRunner` run. Saved chat history is replayed when a new run starts.

## BYOK security

Provider keys continue to be stored using the existing `ProviderProfileStore` and `SecureCrypto` implementation. The key is sent directly from the app to the configured provider over HTTPS; no ForgeMate-owned API proxy or shared platform key is introduced. A key embedded in a user-controlled Android device cannot be treated as secret from the device owner. Do not distribute a shared service key in the APK.

The Responses requests use response chaining (`previous_response_id`) within a run, which requires OpenAI response state to be stored by the API. Review the OpenAI data controls and your own privacy disclosures before using this with sensitive source code. The app already sends selected source context to whichever AI provider the user configures.

## Current scope

This change adds the native Responses transport and retains the existing local function execution model. The model requests tools; ForgeMate validates and executes them through its existing Android workspace, JGit and GitHub tool paths. The model does not receive direct filesystem access or the GitHub credential.

## Validation note

The uploaded source archive does not include `gradle/wrapper/gradle-wrapper.jar`, and this environment has no system Gradle installation or populated Gradle dependency cache. Therefore an Android Gradle compile/test could not be run here. Run `./gradlew :app:testDebugUnitTest :app:assembleDebug` in an environment with the Gradle wrapper JAR and Android SDK available before publishing.
