# Set up Notetaker Open

## Default onboarding

Treat transcription and AI summaries as core features. Skip the optional-feature checklist. After the offline playback check, ask only the unresolved choices below, in order.

- Which speech and summary providers should we use? Recommend Doubao Flash ASR and DeepSeek Flash. Explain where audio and text go and that API charges may apply. Support alternatives or an explicit offline-only request. Never activate a service without the owner's choice.
- Where should private notes go? Offer to create a new private GitHub repository (recommended for agent recall), use an existing private repository, or keep notes on the device. Confirm the account and repository name before creation. Skip this question if the owner has already decided.

Do not prompt for hotwords, alternative STT fields, voice enrollment or Talk during normal onboarding. The local form has Create key and Create token buttons. Use Advanced Settings only for customization. Never ask for secret values in chat.

## Install and verify

Choose the install target before running commands. For a shared device or an explicit onboarding test, build with -PonboardingTest and append --onboarding-test to every setup/setup.py command. This targets only ai.nolee.notetaker.open.onboarding.debug. Otherwise use the regular target ai.nolee.notetaker.open.debug. Check adb shell pm list packages ai.nolee.notetaker.open before installing. Avoid overwriting existing setups. If the requested test package already exists, ask before updating. Never change the kiosk or launcher to work around a blocked launch.

1. Read README.md. On macOS use python3 throughout and follow the Terminal environment instructions. Check dependencies and help install missing tools before building. Use sh gradlew with the included wrapper. An offline smoke test is only the first step. Continue through AI setup unless the owner requested local-only operation. Check Java 17, Android SDK 35, adb, Python 3.10+ and Tk. Use the wrapper in this checkout. Build and test with `gradlew.bat :app:testDebugUnitTest :app:assembleDebug` on Windows or `sh gradlew :app:testDebugUnitTest :app:assembleDebug` elsewhere. Run `python -m unittest discover -s setup`.
2. Run `python setup/setup.py check`. Resolve ambiguous devices with the owner and pass the selected `--serial` to every command. If the device is unavailable, continue building and testing offline while resolving USB access. Install only the selected target via setup/setup.py install with matching flags. Leave other packages, launcher defaults and device settings intact. Never uninstall on a signature mismatch because it erases data.
3. Start with an offline recording and playback check. Have the owner stop recording before installing or applying settings. A restart interrupts capture.
4. Resolve the provider and storage choices above. If private sync was requested, prepare GitHub before opening the form. Use gh auth status (without --show-token) and, if needed, gh auth login --web --git-protocol https with the owner. Confirm the intended account. For a requested new vault, create a fresh private repository with gh repo create OWNER/REPO --private --add-readme. Never reuse an existing repo on a name collision. Check gh repo view OWNER/REPO --json isPrivate,defaultBranchRef,nameWithOwner and stop if it is public or empty. Explain that Create token in the form opens GitHub. Select only this repository with Contents read/write. The device does not need account administration. Never copy the GitHub CLI login token to the device.
5. Explain the data destinations in README.md. Launch `python setup/setup.py configure` (add --repo OWNER/REPO --branch BRANCH to prefill the verified destination for sync) in a visible local window. Let the owner use the creation buttons and type keys directly. For the recommended providers, only the Doubao and DeepSeek keys are needed, plus the device token when syncing. A missing key means incomplete AI onboarding unless the owner explicitly chose limited functionality. Keep credentials out of chat, logs, screenshots, environment files and shell arguments. Do not inspect populated fields or private device files. Applying the form replaces all providers and can resume pending uploads.
   Keep the application source and personal notes separate. Never push the app as part of setup.
6. For agent recall, use setup/install_memory.py with the chosen repository and the requested agent or an isolated skills directory. Use the default GitHub branch for retrieval. Check the repository is private before configuring upload. Do not modify an existing skill or use a different vault as fallback. Verify retrieval of one synthetic session by date, then open that session by ID. Run an explicit sync once the note arrives to bypass the ten-minute cache. Only configure recurring monitoring when requested.
7. Explain the 30-day post-sync retention setting and audio export. Unsynced notes stay local. GitHub holds Markdown only. Device cleanup cannot recover an audio file from GitHub.
8. Have the owner run desired provider checks and apply. Test with a short, non-sensitive spoken decision and one outstanding task. Verify offline playback, export, reconnect, Markdown and any requested private sync. Report each untested path explicitly. Do not include note contents in logs.

## Adapting the pipeline

- Keep the application ID isolated. The local archive must finish independently of connectivity, credentials, speaker identification and summary services.
- For compatible APIs, change the form fields first. For other speech or summary contracts, adapt network/AiClient.kt and the corresponding setup probe together. Keep the default path offline when keys are blank.
- For another storage backend, replace the GitHubClient call in pipeline/SessionProcessor.kt and adapt ProviderConfig plus the wizard. Preserve local Markdown and retry failed writes without retranscribing. Check the destination is private before uploading.
- Retain explicit owner choice for voice enrollment and cloud services. Explain any new data destination before enabling it.
