"use strict";

let setupState = null;
let setupPending = false;
let setupVersion = "";
const setupTitles = { language: "Language", microphone: "Microphone", system: "System audio", whisper: "Speech model", ollama: "Summary provider", test: "Test call" };
const text = (source, values) => escapeHTML(t(source, values));
const setupButton = (id, label, primary = false) => `<button id="${id}" type="button" class="${primary ? "primary" : "secondary"}">${text(label)}</button>`;

async function setupAction(values) {
  if (setupPending) return;
  setupPending = true;
  updateSetupControls();
  try {
    setupState = await api("/api/setup", { method: "POST", body: JSON.stringify(values) });
    setLanguage(setupState.language);
    if (setupState.complete) { $("setup-dialog").close(); toast(t("Ready")); }
    else renderSetup();
    return true;
  } catch (error) {
    $("setup-result").textContent = t(error.message);
    $("setup-result").setAttribute("role", "alert");
    return false;
  } finally { setupPending = false; updateSetupControls(); }
}

function renderSetup() {
  const step = setupState.step;
  setupVersion = step + ":" + setupState.language;
  $("setup-heading").textContent = t("Let's get you ready");
  $("setup-step").textContent = t(setupTitles[step]);
  renderSetupChecklist();
  let body = "";
  if (step === "language") body = `<h2>${text("Choose your language")}</h2><p>${text("Audio and transcripts stay on this computer by default. Cloud features are optional. You can return to this setup from Settings.")}</p><label for="setup-language">${text("UI language")}</label><select id="setup-language"><option value="en">English</option><option value="hi">हिन्दी</option></select><label for="setup-speech-language">${text("Transcript language")}</label><select id="setup-speech-language"><option value="">Auto</option><option value="hi">Hindi / हिन्दी</option><option value="en">English</option><option value="hinglish">Hinglish</option></select>`;
  if (step === "microphone") body = `<p>${text("CallScribe uses your microphone for the You channel. Choose Allow in the system prompt. No call is saved during this permission check.")}</p><label for="setup-mic-device">${text("Microphone")}</label><select id="setup-mic-device"><option value="null">System default</option></select><div class="level"><label for="setup-mic-level">${text("Live mic level")}</label><progress id="setup-mic-level" max="1" value="0"></progress></div>${setupButton("setup-mic", "Allow microphone", true)}<p class="muted">${text("If access is blocked, open system Settings → Privacy & Security → Microphone and allow CallScribe, then retry.")}</p>`;
  if (step === "system") {
    body = `<p>${text("Them captures what you hear. The test plays a short, quiet tone and checks only the system audio channel.")}</p>`;
    if (setupState.system === "Darwin" && setupState.native_system_audio) body += `<p>${text("Native app audio works with speakers, wired earphones and Bluetooth. No BlackHole setup is needed. Allow CallScribe in System Settings → Privacy & Security → Screen & System Audio Recording when asked. Screen Recording is needed only for the app-audio fallback; no screen images are saved.")}</p>`;
    else if (setupState.system === "Darwin") body += `<p><a href="https://existential.audio/blackhole/" target="_blank" rel="noreferrer">${text("Install BlackHole 2ch")}</a></p><ol>${["Open Audio MIDI Setup from Applications → Utilities.", "Click + → Create Multi-Output Device.", "Select your speakers/headphones and BlackHole 2ch. Enable Drift Correction for BlackHole; use the same sample rate on both devices.", "In System Settings → Sound → Output, select the Multi-Output Device. Keep your microphone as input."].map((line) => `<li>${text(line)}</li>`).join("")}</ol>`;
    else body += `<p>${text(setupState.system === "Windows" ? "Windows uses WASAPI loopback. No extra driver or routing setup is needed. Select the speakers/headphones you use for calls, then test." : "Choose a loopback input in your audio configuration, then test.")}</p>`;
    body += `<p id="setup-loopback-status" role="status"></p>${setupButton("setup-check", "Check again")}${setupButton("setup-system-test", "Test system audio", true)}`;
  }
  if (step === "whisper") body = `<p>${text("RAM: {ram} GB · Recommended: {model}", { ram: setupState.ram_gb || "?", model: setupState.recommended_model })}</p><p>${text("Small uses less memory; large-v3-turbo is recommended at 16 GB or more. You can choose any model. Downloads need internet and free disk space. Retry resumes cached partial files after interruption.")}</p><label for="setup-model">${text("Whisper model")}</label><input id="setup-model" list="whisper-models" value="${escapeHTML(setupState.model)}">${setupButton("setup-whisper", "Download / Resume", true)}`;
  if (step === "ollama") body = `<label for="setup-summary-provider">${text("Summary provider")}</label><select id="setup-summary-provider"><option value="ollama">${text("Ollama (local)")}</option><option value="openai_compatible">${text("Cloud API (OpenAI-compatible)")}</option><option value="none">${text("Transcript only")}</option></select><p>${text("Cloud summary: fast, needs internet and an API key; sends the transcript to the chosen server. Ollama: free and private on this computer.")}</p><div id="setup-local-summary"><p>${text("Install the free Ollama app, open it, then choose a model and Pull model. Summaries run on this computer.")}</p><p><a href="https://ollama.com/download" target="_blank" rel="noreferrer">${text("Install Ollama")}</a></p><p id="setup-ollama-status" role="status"></p><label for="setup-ollama-model">${text("Ollama model")}</label><input id="setup-ollama-model" value="${escapeHTML(setupState.ollama_model)}">${setupButton("setup-check", "Check again")}${setupButton("setup-ollama", "Pull model", true)}</div><div id="setup-cloud-summary" hidden><label for="setup-openai_base_url">${text("Cloud API base URL")}</label><input id="setup-openai_base_url" type="url" placeholder="https://api.openai.com/v1" value="${escapeHTML(setupState.openai_base_url)}"><label for="setup-openai_model">${text("Cloud model")}</label><input id="setup-openai_model" value="${escapeHTML(setupState.openai_model)}"><label for="setup-cloud_api_key">${text("Cloud API key")}</label><input id="setup-cloud_api_key" type="password" autocomplete="new-password"><small>${text("Stored only in OS Keychain / Credential Manager")}</small>${setupButton("setup-test-cloud", "Test connection", true)}<p id="setup-cloud-status" role="status"></p></div><p class="muted">${text("You can add summaries later in Settings. Skipping never sends transcript text to a provider.")}</p>`;
  if (step === "test") body = `<p>${text("Speak a short sentence in Hindi or English. We record 10 seconds, show the transcript here and remove the temporary audio. This does not create a saved call.")}</p>${setupButton("setup-test", "Record for 10 seconds", true)}<pre id="setup-transcript" class="setup-transcript" aria-live="polite"></pre>`;
  $("setup-content").innerHTML = body;
  $("setup-result").textContent = "";
  $("setup-result").setAttribute("role", "status");
  $("setup-back").textContent = t("Back");
  $("setup-skip").textContent = t(step === "ollama" ? "Skip, transcript only" : "Set up later");
  $("setup-next").textContent = t(step === "test" ? "Finish" : "Continue");
  $("setup-close").textContent = t("Close");
  $("setup-back").hidden = step === "language";
  $("setup-skip").hidden = step === "language";
  if ($("setup-language")) {
    $("setup-language").value = setupState.language;
    $("setup-language").addEventListener("change", (event) => setupAction({ action: "language", language: event.target.value }));
  }
  if ($("setup-speech-language")) {
    $("setup-speech-language").value = setupState.speech_language;
    $("setup-speech-language").addEventListener("change", (event) => setupAction({ action: "speech", speech_language: event.target.value }));
  }
  if ($("setup-summary-provider")) {
    const provider = $("setup-summary-provider");
    provider.value = ["ollama", "openai_compatible", "none"].includes(setupState.summary_provider) ? setupState.summary_provider : "ollama";
    const showProvider = () => {
      $("setup-local-summary").hidden = provider.value !== "ollama";
      $("setup-cloud-summary").hidden = provider.value !== "openai_compatible";
      renderSetupChecklist();
    };
    provider.addEventListener("change", showProvider); showProvider();
  }
  $("setup-test-cloud")?.addEventListener("click", async () => {
    const button = $("setup-test-cloud"); button.disabled = true;
    try { await testCloudConnection("setup-"); }
    catch (_) { /* Safe error is shown beside the connection controls. */ }
    finally { button.disabled = false; }
  });
  const tasks = { "setup-mic": "microphone", "setup-system-test": "system", "setup-test": "test" };
  for (const [id, kind] of Object.entries(tasks)) $(id)?.addEventListener("click", () => setupAction({ action: "task", kind, ...(kind === "microphone" ? { mic_device: decodeSetupDevice($("setup-mic-device")?.value) } : {}) }));
  $("setup-check")?.addEventListener("click", () => refreshSetupChecks().catch((error) => { $("setup-result").textContent = t(error.message); }));
  $("setup-whisper")?.addEventListener("click", async () => {
    if (await setupAction({ action: "models", model: $("setup-model").value })) await setupAction({ action: "task", kind: "whisper" });
  });
  $("setup-ollama")?.addEventListener("click", async () => {
    const model = $("setup-ollama-model").value;
    if (!await setupAction({ action: "models", ollama_model: model })) return;
    try { await api("/api/models/ollama/pull", { method: "POST", body: "{}" }); }
    catch (error) { $("setup-result").textContent = t(error.message); }
  });
  updateSetupTask();
  refreshSetupAudioDevices().catch(() => {});
  refreshSetupChecks().catch(() => {});
  if ($("setup-dialog").open) $("setup-step").focus({ preventScroll: true });
}
function renderSetupChecklist() {
  if (!setupState) return;
  const steps = setupState.steps.filter((step) => step !== "language");
  const verified = new Set(setupState.verified || []);
  const task = setupState.task;
  const provider = $("setup-summary-provider")?.value || setupState.summary_provider;
  const rows = steps.map((step) => {
    let status = verified.has(step) ? "ready" : setupState.skipped.includes(step) ? "skipped" : "pending";
    if (step === "ollama" && provider === "ollama" && state.diagnostics?.ollama) status = state.diagnostics.ollama.model_available && state.diagnostics.ollama.status === "running" ? "ready" : "unavailable";
    if (step === "ollama" && provider === "openai_compatible" && $("setup-openai_base_url") && state.cloudVerified === $("setup-openai_base_url").value.trim().replace(/\/$/, "") + "|" + $("setup-openai_model").value.trim()) status = "ready";
    if (task.kind === step && ["running", "recording", "transcribing"].includes(task.status)) status = "working";
    if (task.kind === step && task.status === "error") status = "error";
    const label = status === "ready" ? (step === "ollama" && provider === "none" ? "Transcript only" : "Done") : status === "unavailable" ? "Missing" : status === "working" ? "Working…" : status === "error" ? "Try again" : status === "skipped" ? "Set up later" : "Not checked";
    return { step, status, label };
  });
  const done = rows.filter((row) => row.status === "ready").length;
  $("setup-count").textContent = t("{n} of {total} done", { n: done, total: steps.length });
  $("setup-progress").max = steps.length;
  $("setup-progress").value = done;
  $("setup-checklist").innerHTML = rows.map(({ step, status, label }) => `<li class="${status} ${setupState.step === step ? "current" : ""}" ${setupState.step === step ? 'aria-current="step"' : ""}><span class="check-symbol" aria-hidden="true">${status === "ready" ? "✓" : status === "error" ? "!" : status === "working" ? "…" : ""}</span><span class="check-description">${text(setupTitles[step])}<small>${text(label)}</small></span></li>`).join("");
}
function decodeSetupDevice(value) { try { const parsed = JSON.parse(value); return parsed === null ? null : parsed; } catch (_) { return value; } }
async function refreshSetupAudioDevices() {
  if (setupState?.step !== "microphone") return;
  const data = await api("/api/audio/devices");
  const select = $("setup-mic-device"); if (!select) return;
  select.innerHTML = `<option value="null">${text("Automatic (recommended)")}</option>` + data.devices.map((device) => `<option value="${escapeHTML(JSON.stringify(device.id))}">${escapeHTML(device.name)}${device.bluetooth ? " · Bluetooth" : ""}</option>`).join("");
  select.value = JSON.stringify(data.selected);
}

async function refreshSetupChecks() {
  if (!["system", "ollama"].includes(setupState?.step)) return;
  const checks = await api("/api/diagnostics");
  state.diagnostics = checks;
  if ($("setup-loopback-status")) $("setup-loopback-status").textContent = checks.loopback.name + ": " + t(checks.loopback.status === "found" ? "Available" : "Missing");
  if ($("setup-ollama-status")) $("setup-ollama-status").textContent = "Ollama: " + t(checks.ollama.status === "running" ? "Available" : "Missing");
  renderSetupChecklist();
}

function updateSetupControls() {
  if (!setupState) return;
  const downloading = setupState.step === "ollama" && ["checking", "downloading"].includes(state.status?.downloads?.ollama?.status);
  const busy = setupPending || setupState.busy || downloading;
  $("setup-dialog").querySelectorAll("button:not(#setup-close), input, select").forEach((button) => { button.disabled = busy; });
  $("setup-next").disabled = busy || (setupState.step === "test" && !(setupState.task.kind === "test" && setupState.task.status === "ready"));
}

function updateSetupTask() {
  if (!setupState || !$("setup-dialog").open) return;
  const task = setupState.task;
  renderSetupChecklist();
  const relevant = task.kind === setupState.step;
  let message = "";
  if (relevant && task.status === "recording") message = t("Recording… {n}s remaining", { n: Math.ceil(task.remaining || 0) });
  else if (relevant && task.status === "transcribing") message = t("Creating the test transcript…");
  else if (relevant && task.status === "running") message = t("Working…");
  else if (relevant && task.status === "error") message = t(task.message);
  else if (relevant && task.status === "ready") message = t(task.kind === "system" ? "System audio was captured on Them." : task.kind === "microphone" ? "Microphone access is working." : "Ready");
  const download = state.status?.downloads?.[setupState.step === "ollama" ? "ollama" : "whisper"];
  const visible = ["whisper", "ollama"].includes(setupState.step) && download && download.status !== "idle";
  $("setup-download-progress").hidden = !visible;
  $("setup-download-text").textContent = visible ? (uiLanguage === "hi" ? t(download.status === "error" ? "Could not complete this step. Check permissions, your connection and free disk space, then try again." : download.status === "ready" ? "Ready" : "Working…") : download.message) : "";
  if (visible) {
    $("setup-download-progress").max = download.total || 1;
    if (download.total) $("setup-download-progress").value = Math.min(download.completed || 0, download.total);
    else $("setup-download-progress").removeAttribute("value");
    if (download.total) $("setup-download-text").textContent += ` (${Math.round(100 * (download.completed || 0) / download.total)}%)`;
  }
  if (message) { $("setup-result").textContent = message; $("setup-result").setAttribute("role", relevant && task.status === "error" ? "alert" : "status"); }
  if ($("setup-mic-level")) $("setup-mic-level").value = task.level || 0;
  if ($("setup-transcript") && relevant && task.status === "ready") $("setup-transcript").textContent = (task.transcript || t("No speech detected. Check your microphone and try again.")) + (task.mic_only ? "\n\n" + t("Mic only: set up system audio to capture Them as well.") : "");
  updateSetupControls();
}

async function openSetup(restart = false) {
  setupState = restart ? await api("/api/setup", { method: "POST", body: JSON.stringify({ action: "reopen" }) }) : await api("/api/setup");
  setLanguage(setupState.language);
  renderSetup();
  if (!$("setup-dialog").open) $("setup-dialog").showModal();
  $("setup-step").focus({ preventScroll: true });
}
$("setup-back").addEventListener("click", () => setupAction({ action: "back" }));
$("setup-next").addEventListener("click", async () => {
  if (setupState?.step === "ollama") {
    const values = { action: "summary", summary_provider: $("setup-summary-provider").value, ollama_model: $("setup-ollama-model").value, openai_base_url: $("setup-openai_base_url").value, openai_model: $("setup-openai_model").value };
    if (values.summary_provider === "openai_compatible" && $("setup-cloud_api_key").value) {
      try { await testCloudConnection("setup-"); } catch (_) { return; }
    }
    if (!await setupAction(values)) return;
  }
  await setupAction({ action: "next" });
});
$("setup-skip").addEventListener("click", () => setupAction({ action: "skip" }));
$("setup-close").addEventListener("click", () => { $("setup-dialog").close(); toast(t("Setup can be resumed from Settings.")); });
$("open-setup").addEventListener("click", () => openSetup(setupState?.complete).catch((error) => toast(t(error.message), true)));
$("copy-diagnostics").addEventListener("click", async () => {
  try { const report = await api("/api/diagnostics/copy"); await copyText(report.text); toast(t("Diagnostics copied")); }
  catch (error) { toast(t(error.message), true); }
});
$("ui-language").addEventListener("change", async (event) => {
  try { setupState = await api("/api/setup", { method: "POST", body: JSON.stringify({ action: "language", language: event.target.value }) }); setLanguage(setupState.language); }
  catch (error) { toast(t(error.message), true); }
});
async function pollSetup() {
  try {
    if ($("setup-dialog").open || state.view === "settings") {
      setupState = await api("/api/setup");
      if ($("setup-dialog").open) {
        if (setupVersion !== setupState.step + ":" + setupState.language) { renderSetup(); $("setup-step").focus({ preventScroll: true }); }
        else updateSetupTask();
      }
      const testing = setupState.busy && setupState.task.kind === "microphone";
      $("mic-level").value = testing ? setupState.task.level || 0 : 0;
      $("test-mic").disabled = setupState.busy;
      if (!testing && setupState.task.kind === "microphone") $("mic-test-status").textContent = t(setupState.task.status === "error" ? setupState.task.message : "Microphone access is working.");
    }
  } catch (_) { /* The shared connection status reports connectivity failures. */ }
  setTimeout(pollSetup, 750);
}
api("/api/setup").then((value) => { setupState = value; setLanguage(value.language); if (!value.complete) return openSetup(); }).catch((error) => toast(t(error.message), true));
pollSetup();
