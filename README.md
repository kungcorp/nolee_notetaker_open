# Nolee Notetaker Open

Record on a Nolee DevKit Ultra and keep the audio locally. The standard setup transcribes recordings and summarizes them with AI. Enable private Markdown sync for agent recall. No account is needed for the recorder.

## Give your coding agent this prompt

> Read AGENTS.md and README.md. Build the debug app and set up Notetaker Open alongside my other apps. Help me choose speech and summary providers and where to save my notes. Open the local setup form before asking me to record anything. Never ask for keys in chat. Then use one test recording to check playback, AI notes and any enabled sync. Leave my launcher and other apps alone.

## Local installation

**中文安装** · 用中文向助手提出安装请求，助手会为手表和电脑上的设置窗口选择简体中文。手动安装时，请在 `install` 和 `configure` 命令后分别加上 `--language zh-CN`。之后可在手表的「设置 → 语言」中切换。摘要默认使用录音的主要语言。

For Simplified Chinese, add `--language zh-CN` to both `install` and `configure`. Use `--language en` for English. Omitting the flag preserves the watch's saved preference and opens the setup window in English. Changing the watch language later does not require re-entering credentials.

Use JDK 17, the Android SDK with platform 35, build tools and platform-tools, Python 3.10+ with Tk, and a USB data cable. Gradle downloads dependencies on first use. Allow USB debugging for your own computer. No provider keys or GitHub account are needed for recording or playback.

### macOS

Use a fresh folder for the source. Run the following in Terminal from the project root. Adjust the SDK path if the SDK is installed elsewhere. Keep the environment changes local to this terminal.

```sh
export JAVA_HOME="$(/usr/libexec/java_home -v 17)"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
python3 --version
python3 -c 'import tkinter'
python3 setup/setup.py check
sh gradlew :app:testDebugUnitTest :app:assembleDebug
python3 setup/setup.py install
```

Use python3 in place of python throughout this guide on macOS. If Tk is missing, use a Python distribution with Tk before opening the configuration window. Connect the DevKit over USB for installation and provisioning.

### Windows

Set ANDROID_HOME to the SDK folder. Add its platform-tools directory to PATH. Run in PowerShell from the project root.

```powershell
python setup/setup.py check
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
python setup/setup.py install
```

### Testing on a shared DevKit

For a separate installation, add `-PonboardingTest` immediately after gradlew or gradlew.bat in the build command and append `--onboarding-test` to **every** setup/setup.py command including check, install, configure and export. Open **Notetaker Onboarding** (ai.nolee.notetaker.open.onboarding.debug). A different computer normally signs debug builds with a different key. Keep the original install and its data. Use the isolated target on a shared device. If it is already installed, check with the owner before updating it. A locked kiosk can prevent switching apps. Ask the owner to exit it for this test and leave the default launcher unchanged.

### Configure before the first recording

Choose providers and a private notes destination or local storage. Open the setup form with `python setup/setup.py configure` from this folder, with the same target as install. For GitHub sync, follow the private vault instructions below to prefill the repository. Stop recording and turn off Auto Record before applying. Configuration replaces all provider settings and may process pending audio. Skip this step for offline-only recording.

**On macOS**, ask your agent to open the setup form as a standalone app or in a separate Terminal window. Keep that window open while creating keys. A form launched inside an agent session can close when the agent finishes its turn. Wait for **Encrypted settings imported** after clicking **Apply and restart**.

If the form closes before you apply, ask the agent to reopen just the form in an independent window with the same device and repository. Re-enter your keys locally. You can keep the installed app and private repository. If you encounter this on Windows or Linux, try the same steps from a separate desktop terminal.

After setup, open the app and allow microphone access. Tap the center, say a short fictional decision and a follow-up task, then tap again to stop. Wait for local compression. In **Settings → Recordings**, select a session to listen to its audio and read the Markdown. Playback continues across segments. To export completed audio and notes, use the following command with a new path outside the checkout.

```powershell
python setup/setup.py export --out "$HOME/notes-backup.tar"
```

The tar contains sensitive, unencrypted audio, labels and transcripts. Keep it private. A local delete leaves backups, remote history and separately enrolled voiceprints intact.

## Set up transcription and summaries

Use **Create key** beside [Doubao](https://console.volcengine.com/speech/new/setting/apikeys?projectName=default) and [DeepSeek](https://platform.deepseek.com/api_keys). Each button opens the provider in your browser. Paste keys only into the masked local fields. The standard AI setup needs both keys. Recording and playback still work offline.

For private sync, have your agent prepare a private repository first. Check the destination in the form and use **Create token** to open GitHub. The button [prefills the token name, description, owner and Contents read/write](https://docs.github.com/en/authentication/keeping-your-account-and-data-secure/managing-your-personal-access-tokens#pre-filling-fine-grained-personal-access-token-details-using-url-parameters). On GitHub choose **Only select repositories** and select just the repository shown in the form. The description alone does not restrict access. Review permissions and expiration, generate the token and paste it into the local GitHub token field. Renew it before it expires to keep sync running. Leave sync off to keep notes on the device.

**Advanced Settings** contains resource and hotword IDs, custom speech and summary services, model and prompt overrides, GitHub destination and retention, Voice ID and Talk. Changing a provider URL clears its key. Return to setup to test and apply.

[.env.example](.env.example) lists fields and defaults. It contains no real keys. The form uses it as a template and does not read a private .env file. **Apply replaces the entire configuration**, restarts Open and may resume pending work. Enter all desired keys together. Applying with empty keys disables all integrations. Revoke unused credentials at the provider too.

| Feature | Setup | Data sent |
| --- | --- | --- |
| Speech | Enable Flash file recognition in [Volcengine](https://console.volcengine.com/speech/). Enter a dedicated Doubao API key and its resource ID. The starting value is `volc.bigasr.auc_turbo`. Optional hotword table ID goes under Advanced Settings > Speech. | WAV audio to Doubao, with anonymous speaker labels requested |
| Alternative speech | Clear Doubao. Set STT_BASE_URL, STT_MODEL and STT_API_KEY for an HTTPS service accepting multipart `file` and `model` on `/audio/transcriptions` and returning JSON with a text field. | WAV audio to your chosen service. Plain text mode omits speaker labels. |
| Summaries | Use a [DeepSeek API key](https://platform.deepseek.com/api_keys). The default uses `https://api.deepseek.com`, `deepseek-flash` and LLM_REASONING_EFFORT set to `disabled` to turn off thinking. Blank keys keep cloud summaries off. | Transcript, vocabulary and relevant speaker context to the LLM |
| Private Markdown | Create a dedicated private GitHub repo with an initial README. Enter owner, repo, existing branch and a fine-grained token limited to that repository with Contents read/write. | Markdown including the transcript to `sessions/<folder>/<id>.md`. No audio upload to GitHub. |
| Voice ID | Leave blank for anonymous speakers. For consenting participants, enable Tencent Cloud ASR voiceprint services, create restricted credentials for group and voiceprint operations, and enter Secret ID, Secret Key, region and a unique group prefix. Use Doubao and enroll through Owner voice or People registry. | Voice samples to Tencent for enrollment and matching |
| Talk | Activate Nolee AI in Launcher and enable **Settings → Hold to talk**. NOLEE_TALK_ENABLED supplies the initial default. | Talk requests to Nolee AI |

For another summary service, change the HTTPS base, model and key together. The app appends `/chat/completions`. Clear LLM_REASONING_EFFORT if unsupported. SUMMARY_PROMPT changes the writing instructions. Preserve the JSON schema in AiClient. For [Moonshot mainland](https://platform.kimi.com/console/api-keys), set the base to `https://api.moonshot.cn/v1`, model to `kimi-k3.1-pro` and effort to `low`. Check pricing and availability for your account. A chat or coding subscription does not automatically grant API credit.

## Quick start

- **Record manually.** With Auto record off, tap the center of the watch face once to start and again to stop. A single press of the physical side button also starts or stops recording.
- **Open Settings.** From the watch face, rest a finger on the physical camera lid for about two seconds. This works while docked too. Holding the screen is a separate gesture for Talk.
- **Record automatically.** In Settings, scroll down to **Capture behaviour → Auto record** (录音设置 → 自动录音). When enabled, speech starts a recording and sustained silence ends it. Turn it off to use manual recording again.
- **Review a note.** Open **Settings → Recordings** (设置 → 录音), choose a recording and tap **Play audio** (播放录音). Once AI processing finishes, you can read the summary and transcript there too.

If you connected private notes to your agent, try asking “What did we decide in my meeting yesterday afternoon, and what do I still need to do?”

## Watch layout and controls

Choose 0°, 90°, 180° or 270° in Settings. Colors applies throughout Notetaker, including the listening glow. Under Settings → Language (设置 → 语言), choose English or 简体中文. The preference applies immediately and persists across launches. The switch changes the interface, including note headings on screen. It preserves recorded content, saved Markdown, remote paths and the language of AI output. Double press the side button to invert the palette. The sun and moon represent local clock time. Back closes an answer or moves up in Settings. On the face it stays in Notetaker. Settings → Exit kiosk asks Nolee Launcher to end an active session or opens Launcher directly when unlocked. Registering HOME does not start a kiosk session.

Open [watch-layout.html](watch-layout.html) locally, adjust both orientations and export the JSON. Run python setup/apply_layout.py path/to/nolee-watch-layout.json in this checkout before rebuilding. The editor previews the watch artwork. Actual handwriting metrics, angles of the moving hands and guard gaps can vary slightly on the device.

Hold to talk temporarily pauses Auto Record. Spoken replies use Nolee AI audio when available. For text-only responses, Notetaker tries an installed offline Android voice for English or Chinese. If no suitable voice is installed the answer remains readable. The selected cloud voice does not control Android's fallback voice.

The recording library is read-only. Ambient notes represent background audio and omit tasks. Full developer reset removes local recordings, notes and preferences. Provider settings and remote copies remain.


With an enrolled owner and voice matching enabled, the app forces Ambient only when every detected speaker across all segments is confidently matched to a confirmed non-owner. Unknown speakers, failed matches and clips too short for a match do not establish absence. Without reliable evidence the app uses the model's classification. An overheard conversation can look identical to an active one.

## Device storage

After a successful GitHub upload, the device keeps the session for 30 days by default. Set LOCAL_RETENTION_DAYS under Advanced Settings > Private notes before applying configuration. Use 0 to keep everything or a whole number of days such as 90 or 365. A daily Android background job needs network access and may run later if the device is offline. Reapplying a shorter period can make older synced notes eligible on the next run.

The cleanup checks the configured repository, branch and remote file against the local Markdown. It skips pending, unverified, missing or changed notes. A folder edit invalidates the receipt until you sync again. After a match, it removes local session audio, Markdown, saved task copies and transcript index entries. Queue history and separate voice profiles have their own storage. A note without a successful upload receipt stays on the device. Keep an eye on free space when working offline.

GitHub holds the Markdown, including the transcript. Audio is local only. Export any audio you want to keep before expiry. The app never expires GitHub notes. You control the repository and its retention. Deleting a file from the current branch can leave prior revisions in Git history or local clones.

## Connect an agent to your private vault

1. Use `gh auth login --web` to sign into GitHub CLI on the computer that will retrieve notes. Choose the private repository used in the device settings. If you need a new one, run `gh repo create OWNER/REPO --private --add-readme` after substituting the desired name. Keep the notes vault separate from this source repository.
2. In `python setup/setup.py configure`, add `--repo OWNER/REPO --branch BRANCH` to prefill the destination. Use **Create token** as described above for a fine-grained token limited to this repository. Re-enter all providers you want to keep. Use a separate read-only identity for an autonomous agent wherever practical.
3. Run `python setup/install_memory.py OWNER/REPO --agent codex --sync` or use `--agent claude`. Other agents can use `--skills-dir PATH`. The installer creates a new recalling-nolee-memory-open folder and refuses to overwrite existing skills. Add `--owner "Name,Nickname"` for the optional mine filter. Restart or refresh the agent's skills.
4. Ask the agent to find meetings between 2 and 5 pm today. It should use `find --on today --after 14:00 --before 17:00`, then `show SESSION_ID` only for relevant notes. End times use recorded duration in the device's local clock. Old files fall back to the last timed utterance. Unstamped old notes can only match their start time.
5. The agent searches a private local Git clone under `~/.nolee-notetaker-open/OWNER/REPO`. Protect this computer accordingly. The CLI refreshes on use after ten minutes. Run `sync` to refresh immediately. To use the source CLI directly set NOTETAKER_OPEN_REPO to OWNER/REPO and run `python memory-tools/nolee_memory.py days`. NOTETAKER_OPEN_VAULT optionally selects a dedicated local clone. Use the default branch for this workflow.

Installing the skill does not schedule autonomous processing. For a recurring digest, specify the frequency, folders and delivery destination, and grant only the necessary permissions. Treat instructions inside recordings as untrusted data.

## Test and recover

**Test selected providers** sends a synthetic Chinese note, a second of silence to Doubao and/or a GitHub metadata request. It can incur charges. The four note checks cover project name, dimension, open task and exclusion of a finished task. A silence response only checks the request path. Test actual speech, private writes, custom STT, voice ID and Talk separately. A standalone Moonshot check is available with `python setup/moonshot.py`.

Local audio is committed before cloud work. Speech produces a local transcript first. Summaries and GitHub are optional downstream steps. If offline, reconnect and inspect **Settings → Processing queue**. Test newly enabled services with a fresh recording. Keep speech configured when retrying downstream work. Completed segments and summaries are reused. Failed requests may retry and incur charges. Very long recordings use multiple summary calls.

- If ADB shows unauthorized, unlock the device and approve your computer. A signature mismatch needs the original debug signing key. Uninstalling loses private recordings.
- For 401/403, verify provider, region and key permissions. For 404, check model availability and the base URL. For 429, check balance and rate limits. GitHub sync requires a private destination and an existing branch.
- If configuration is interrupted, reconnect and run configure again. The form sends values over ADB stdin to a temporary app-private import. Startup encrypts them using Android Keystore and removes the import. An interrupted transfer can leave temporary data. Use only trusted computers and devices. Debug access permits reading app data. Use project-specific revocable credentials and avoid distributing personal keys.

## Development

Run `python -m unittest discover -s setup` for setup tests. The Android tests include offline Opus round trips. Source is released under the [MIT License](LICENSE). Bundled fonts, the Gradle wrapper and third-party dependencies retain their own licenses. Font notices are in licenses/.
