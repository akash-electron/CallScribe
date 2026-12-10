"use strict";

let setupState = null;
let setupPending = false;
let setupVersion = "";
const setupTitles = { language: "Language", microphone: "Microphone", system: "System audio", whisper: "Speech model", ollama: "Local summaries", test: "Test recording" };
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
  $("setup-heading").textContent = t("Set up CallScribe");
  $("setup-step").textContent = t("Step {n} of {total}", { n: setupState.index + 1, total: setupState.steps.length }) + " · " + t(setupTitles[step]);
  $("setup-progress").max = setupState.steps.length;
  $("setup-progress").value = setupState.index + 1;
  let body = "";
  if (step === "language") body = `<h2>${text("Choose your language")}</h2><p>${text("Audio and transcripts stay on this computer. You can return to this setup from Settings.")}</p><label for="setup-language">${text("UI language")}</label><select id="setup-language"><option value="en">English</option><option value="hi">हिन्दी</option></select>`;
  if (step === "microphone") body = `<p>${text("CallScribe uses your microphone for the You channel. Choose Allow in the system prompt. No call is saved during this permission check.")}</p>${setupButton("setup-mic", "Allow microphone", true)}<p class="muted">${text("If access is blocked, open system Settings → Privacy & Security → Microphone and allow CallScribe, then retry.")}</p>`;
  if (step === "system") {
    body = `<p>${text("Them captures what you hear. The test plays a short, quiet tone and checks only the system audio channel.")}</p>`;
    if (setupState.system === "Darwin") body += `<p><a href="https://existential.audio/blackhole/" target="_blank" rel="noreferrer">${text("Install BlackHole 2ch")}</a></p><ol>${["Open Audio MIDI Setup from Applications → Utilities.", "Click + → Create Multi-Output Device.", "Select your speakers/headphones and BlackHole 2ch. Enable Drift Correction for BlackHole; use the same sample rate on both devices.", "In System Settings → Sound → Output, select the Multi-Output Device. Keep your microphone as input."].map((line) => `<li>${text(line)}</li>`).join("")}</ol>`;
    else body += `<p>${text(setupState.system === "Windows" ? "Windows uses WASAPI loopback. No extra driver or routing setup is needed. Select the speakers/headphones you use for calls, then test." : "Choose a loopback input in your audio configuration, then test.")}</p>`;
    body += `<p id="setup-loopback-status" role="status"></p>${setupButton("setup-check", "Check again")}${setupButton("setup-system-test", "Test system audio", true)}`;
  }
  if (step === "whisper") body = `<p>${text("RAM: {ram} GB · Recommended: {model}", { ram: setupState.ram_gb || "?", model: setupState.recommended_model })}</p><p>${text("Small uses less memory; large-v3-turbo is recommended at 16 GB or more. You can choose any model. Downloads need internet and free disk space. Retry resumes cached partial files after interruption.")}</p><label for="setup-model">${text("Whisper model")}</label><input id="setup-model" list="whisper-models" value="${escapeHTML(setupState.model)}">${setupButton("setup-whisper", "Download / Resume", true)}`;
  if (step === "ollama") body = `<p>${text("Install the free Ollama app, open it, then choose a model and Pull model. Summaries run on this computer.")}</p><p><a href="https://ollama.com/download" target="_blank" rel="noreferrer">${text("Install Ollama")}</a></p><p id="setup-ollama-status" role="status"></p><label for="setup-ollama-model">${text("Ollama model")}</label><input id="setup-ollama-model" value="${escapeHTML(setupState.ollama_model)}">${setupButton("setup-check", "Check again")}${setupButton("setup-ollama", "Pull model", true)}<p class="muted">${text("You can add summaries later in Settings. Skipping never sends transcript text to a provider.")}</p>`;
  if (step === "test") body = `<p>${text("Speak a short sentence in Hindi or English. We record 10 seconds, show the transcript here and remove the temporary audio. This does not create a saved call.")}</p>${setupButton("setup-test", "Record for 10 seconds", true)}<pre id="setup-transcript" class="setup-transcript" aria-live="polite"></pre>`;
  $("setup-content").innerHTML = body;
  $("setup-result").textContent = "";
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
  const tasks = { "setup-mic": "microphone", "setup-system-test": "system", "setup-test": "test" };
  for (const [id, kind] of Object.entries(tasks)) $(id)?.addEventListener("click", () => setupAction({ action: "task", kind }));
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
  refreshSetupChecks().catch(() => {});
}

async function refreshSetupChecks() {
  if (!["system", "ollama"].includes(setupState?.step)) return;
  const checks = await api("/api/diagnostics");
  if ($("setup-loopback-status")) $("setup-loopback-status").textContent = checks.loopback.name + ": " + t(checks.loopback.status === "found" ? "Available" : "Missing");
  if ($("setup-ollama-status")) $("setup-ollama-status").textContent = "Ollama: " + t(checks.ollama.status === "running" ? "Available" : "Missing");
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
  if (message) $("setup-result").textContent = message;
  if ($("setup-transcript") && relevant && task.status === "ready") $("setup-transcript").textContent = (task.transcript || t("No speech detected. Check your microphone and try again.")) + (task.mic_only ? "\n\n" + t("Mic only: set up system audio to capture Them as well.") : "");
  updateSetupControls();
}

async function openSetup(restart = false) {
  setupState = restart ? await api("/api/setup", { method: "POST", body: JSON.stringify({ action: "reopen" }) }) : await api("/api/setup");
  setLanguage(setupState.language);
  renderSetup();
  if (!$("setup-dialog").open) $("setup-dialog").showModal();
}
$("setup-back").addEventListener("click", () => setupAction({ action: "back" }));
$("setup-next").addEventListener("click", () => setupAction({ action: "next" }));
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
    if ($("setup-dialog").open) {
      setupState = await api("/api/setup");
      if (setupVersion !== setupState.step + ":" + setupState.language) renderSetup();
      else updateSetupTask();
    }
  } catch (_) { /* The shared connection status reports connectivity failures. */ }
  setTimeout(pollSetup, 750);
}
api("/api/setup").then((value) => { setupState = value; setLanguage(value.language); if (!value.complete) return openSetup(); }).catch((error) => toast(t(error.message), true));
pollSetup();
