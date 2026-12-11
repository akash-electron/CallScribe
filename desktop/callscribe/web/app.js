"use strict";

const $ = (id) => document.getElementById(id);
let uiSecret = new URLSearchParams(location.hash.slice(1)).get("ui") || "";
try {
  if (uiSecret) sessionStorage.setItem("callscribe-ui", uiSecret);
  else uiSecret = sessionStorage.getItem("callscribe-ui") || "";
} catch (_) { /* The launch fragment still works if session storage is unavailable. */ }
history.replaceState(null, "", location.pathname + location.search);
const state = { view: "home", selected: null, detail: null, detailVersion: "", callsVersion: "", status: null, busy: false, listRequest: 0, detailRequest: 0, rules: null, apps: [], uploadMaxMB: 200, audioURL: null, qrURL: null };
const escapeHTML = (value) => String(value ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
const callURL = (id) => `/api/calls/${encodeURIComponent(id)}`;
const statusLabel = (status) => t({ summary_pending: "Summary pending", processing: "Processing", ready: "Ready", error: "Needs attention" }[status] || status);
const duration = (seconds) => { const n = Math.max(0, Math.floor(seconds || 0)); return `${String(Math.floor(n / 60)).padStart(2, "0")}:${String(n % 60).padStart(2, "0")}`; };
const badge = (call) => `<span class="badge ${escapeHTML(call.status)}">${escapeHTML(statusLabel(call.status))}</span>`;
function appIcon(name) {
  const video = /meet|zoom|teams|facetime/i.test(name);
  const path = video ? '<rect x="3" y="6" width="12" height="12" rx="3"/><path d="m15 10 6-4v12l-6-4"/>' : '<path d="m7 3 3 5-3 3c2 3 3 4 6 6l3-3 5 3-2 4C11 22 2 13 3 5Z"/>';
  return `<span class="app-icon" aria-hidden="true"><svg viewBox="0 0 24 24">${path}</svg></span>`;
}
const uiText = (source, values) => escapeHTML(t(source, values));

async function api(path, options = {}) {
  let response, result;
  try {
    response = await fetch(path, { ...options, headers: { ...(options.body && !(options.body instanceof FormData) ? { "Content-Type": "application/json" } : {}), ...options.headers, "X-CallScribe-UI": uiSecret } });
    result = await response.json();
  } catch (_) { throw new Error(t("Connection lost. Restart CallScribe to reconnect.")); }
  if (!response.ok) { const error = new Error(result.error || "The request could not be completed."); error.fields = result.errors; throw error; }
  return result;
}
async function mediaBlob(path) {
  const response = await fetch(path, { headers: { "X-CallScribe-UI": uiSecret } });
  if (!response.ok) throw new Error("Saved media could not be loaded. Reopen the desktop window.");
  return URL.createObjectURL(await response.blob());
}
function toast(message, error = false) {
  $("toast").textContent = t(message);
  $("toast").setAttribute("role", error ? "alert" : "status");
  $("toast").hidden = false;
  clearTimeout(toast.timeout);
  toast.timeout = setTimeout(() => { $("toast").hidden = true; }, error ? 9000 : 4500);
}
function showView(view) {
  state.view = view;
  for (const name of ["home", "detail", "settings"]) $(`${name}-view`).hidden = name !== view;
  $("home-button").classList.toggle("selected", view === "home");
  $("settings-button").classList.toggle("selected", view === "settings");
  for (const name of ["home", "settings"]) {
    if (view === name) $(`${name}-button`).setAttribute("aria-current", "page");
    else $(`${name}-button`).removeAttribute("aria-current");
  }
  updateSelection();
  $("main").scrollTop = 0;
}
function updateSelection() {
  document.querySelectorAll(".call-row").forEach((row) => {
    const selected = row.dataset.id === state.selected && state.view === "detail";
    row.classList.toggle("selected", selected);
    if (selected) row.setAttribute("aria-current", "page"); else row.removeAttribute("aria-current");
  });
}
async function loadCalls() {
  const request = ++state.listRequest;
  const result = await api(`/api/calls?q=${encodeURIComponent($("search").value)}`);
  if (request !== state.listRequest) return;
  const version = JSON.stringify(result.calls);
  if (version === state.callsVersion) return;
  state.callsVersion = version;
  const focused = document.activeElement?.closest(".call-row")?.dataset.id;
  $("call-count").textContent = result.calls.length;
  $("calls").innerHTML = result.calls.length ? result.calls.map((call) => `
    <button class="call-row" data-id="${escapeHTML(call.id)}" title="${escapeHTML(call.title + '\n' + call.summary_preview)}">
      ${appIcon(call.app_name)}<span class="call-row-content"><span class="call-row-top"><span class="call-row-title">${escapeHTML(call.title)}</span><time>${escapeHTML(call.time)}</time></span>
      <span class="call-preview">${escapeHTML(call.app_name)} · ${escapeHTML(call.summary_preview || t("No summary yet"))}</span>
      <span class="call-row-meta"><span>${escapeHTML(call.date)} · ${duration(call.duration)}</span>${badge(call)}</span></span>
    </button>`).join("") : `<p class="list-hint">${uiText($("search").value ? "No matching calls. Try another word." : "Your calls will appear here. Start recording or import audio.")}</p>`;
  updateSelection();
  if (focused) [...document.querySelectorAll(".call-row")].find((row) => row.dataset.id === focused)?.focus();
}

// A deliberately small Markdown renderer. Escape text first, then add only
// local formatting tags; note content can never inject HTML or remote assets.
function inlineMarkdown(text) { return escapeHTML(text).replace(/\*\*(.+?)\*\*/g, "<strong>$1</strong>").replace(/`([^`]+)`/g, "<code>$1</code>").replace(/\*([^*\n]+)\*/g, "<em>$1</em>"); }
function markdown(text) {
  let list = false;
  const html = [];
  for (const line of String(text).split("\n")) {
    const item = line.match(/^\s*(?:[-*+] |\d+[.)] )(.*)$/);
    if (item) { if (!list) { html.push("<ul>"); list = true; } html.push(`<li>${inlineMarkdown(item[1])}</li>`); }
    else { if (list) { html.push("</ul>"); list = false; } if (line.trim()) html.push(`<p>${inlineMarkdown(line.replace(/^>\s?/, ""))}</p>`); }
  }
  if (list) html.push("</ul>");
  return html.join("");
}
async function selectCall(id, focus = true) {
  state.selected = id;
  state.detailVersion = "";
  showView("detail");
  $("detail-view").innerHTML = `<p class="muted">${uiText("Loading call…")}</p>`;
  await refreshDetail();
  if (focus) $("main").focus({ preventScroll: true });
}
async function refreshDetail() {
  if (!state.selected || state.view !== "detail") return;
  const id = state.selected;
  const request = ++state.detailRequest;
  const call = await api(callURL(id));
  if (id !== state.selected || state.view !== "detail" || request !== state.detailRequest) return;
  const version = JSON.stringify(call);
  if (version === state.detailVersion) return;
  state.detailVersion = version;
  state.detail = call;
  const oldAudio = $("call-audio");
  const oldPosition = oldAudio?.currentTime || 0;
  const wasPlaying = oldAudio && !oldAudio.paused;
  const blocked = call.status === "processing";
  const hasNote = Boolean(call.markdown);
  $("detail-view").innerHTML = `
    <header class="detail-heading"><div class="detail-title">${appIcon(call.app_name)}<h2>${escapeHTML(call.title)}</h2></div><div class="call-meta"><span>${escapeHTML(call.app_name)}</span><time>${escapeHTML(call.date)} · ${escapeHTML(call.time)}</time><span>${duration(call.duration)}</span>${badge(call)}</div>
      <div class="detail-actions"><button class="secondary" data-action="resummarize" ${blocked || !hasNote ? "disabled" : ""}>${uiText("Reprocess summary")}</button><button class="secondary" data-action="reveal" ${!hasNote ? "disabled" : ""}>${uiText(navigator.userAgent.includes("Mac") ? "Open in Finder" : "Open in Explorer")}</button><button class="secondary" data-action="copy" ${!call.summary ? "disabled" : ""}>${uiText("Copy summary")}</button><button class="danger" data-action="delete" ${blocked || !hasNote ? "disabled" : ""}>${uiText("Delete")}</button></div>
    </header>
    ${call.status === "summary_pending" ? `<div class="notice"><p>${uiText("Your full transcript is saved. Check your summary provider in Settings, then choose Reprocess summary.")}</p></div>` : ""}
    ${blocked ? `<div class="notice"><p>${uiText(call.stage === "summarizing" ? "Summarizing your transcript…" : "Transcribing your audio…")} ${uiText("This call will update when it is ready.")}</p></div>` : ""}
    ${call.error ? `<div class="notice"><p>${escapeHTML(call.error)}</p></div>` : ""}
    ${call.recording_warning ? `<div class="notice"><p>${escapeHTML(call.recording_warning)}</p></div>` : ""}
    ${call.audio_url ? `<div class="audio-block"><audio id="call-audio" controls preload="metadata" aria-label="${uiText("Saved recording")}"></audio><p class="audio-caption">${uiText("Saved recording. Click any transcript line to jump to that moment.")}</p></div>` : ""}
    <div class="summary-content">${call.sections.map((section) => `<section class="summary-section ${section.kind === "actions" ? "actions" : ""}"><h3>${uiText(section.title)}</h3>${section.kind === "actions" && section.items.length ? `<ul class="action-list">${section.items.map((item) => `<li><label><input type="checkbox" data-action-index="${item.index}" ${item.checked ? "checked" : ""} ${blocked ? "disabled" : ""}><span>${inlineMarkdown(item.text)}</span></label></li>`).join("")}</ul>` : markdown(section.body)}</section>`).join("")}</div>
    ${call.transcript ? `<section class="transcript-section"><h3>${uiText("Full transcript")}</h3><p>${uiText(call.audio_url ? "Select a line to play from its timestamp." : "The saved audio for this older note could not be found.")}</p><div id="transcript-lines">${call.segments.map((segment) => `<button class="transcript-line ${["You", "Them"].includes(segment.speaker) ? segment.speaker.toLowerCase() : "speaker"}" data-seek="${Number(segment.start) || 0}" ${!call.audio_url ? 'disabled' : ""}><time>${escapeHTML(segment.timestamp)}</time><span class="speaker">${uiText(segment.speaker)}</span><span class="words">${escapeHTML(segment.text)}</span></button>`).join("")}</div></section>` : ""}`;
  const audio = $("call-audio");
  if (audio) {
    audio.addEventListener("loadedmetadata", () => { if (oldPosition) audio.currentTime = oldPosition; if (wasPlaying) audio.play().catch(() => {}); }, { once: true });
    audio.addEventListener("error", () => toast("The recording could not play. Open it in Finder or Explorer to use your audio player.", true));
    audio.addEventListener("timeupdate", () => {
      const lines = [...document.querySelectorAll(".transcript-line")];
      let active = -1;
      lines.forEach((line, index) => { if (Number(line.dataset.seek) <= audio.currentTime) active = index; });
      lines.forEach((line, index) => line.classList.toggle("playing", index === active));
    });
    const audioURL = await mediaBlob(call.audio_url);
    if (state.selected !== id || $("call-audio") !== audio) { URL.revokeObjectURL(audioURL); return; }
    if (state.audioURL) URL.revokeObjectURL(state.audioURL);
    state.audioURL = audioURL;
    audio.src = audioURL;
  }
}
async function copyText(text) {
  try { await navigator.clipboard.writeText(text); }
  catch (_) {
    const field = document.createElement("textarea"); field.value = text; document.body.appendChild(field); field.select();
    const copied = document.execCommand("copy"); field.remove();
    if (!copied) throw new Error("Copy was unavailable. Open the note in Finder or Explorer to copy its summary.");
  }
}
$("detail-view").addEventListener("click", async (event) => {
  const line = event.target.closest("[data-seek]");
  if (line && $("call-audio")) {
    const audio = $("call-audio");
    const seek = () => { audio.currentTime = Number(line.dataset.seek); audio.play().catch((error) => { if (error.name !== "AbortError" && audio.isConnected) toast(error.message, true); }); };
    if (audio.readyState) seek(); else { audio.addEventListener("loadedmetadata", seek, { once: true }); audio.load(); }
    return;
  }
  const button = event.target.closest("[data-action]");
  if (!button || button.disabled) return;
  const action = button.dataset.action;
  if (action === "delete") { $("delete-dialog").showModal(); return; }
  button.disabled = true;
  try {
    if (action === "copy") { await copyText(state.detail.summary); toast("Summary copied"); }
    else if (action === "reveal") await api(callURL(state.selected) + "/reveal", { method: "POST" });
    else if (action === "resummarize") { await api(callURL(state.selected) + "/resummarize", { method: "POST" }); await refreshDetail(); await loadCalls(); }
  } catch (error) { toast(error.message, true); }
  finally { button.disabled = false; }
});
$("detail-view").addEventListener("change", async (event) => {
  const checkbox = event.target.closest("[data-action-index]");
  if (!checkbox) return;
  const id = state.selected;
  checkbox.disabled = true;
  try {
    await api(callURL(id) + "/actions", { method: "PATCH", body: JSON.stringify({ index: Number(checkbox.dataset.actionIndex), checked: checkbox.checked }) });
    // Keep keyboard focus on the checkbox instead of redrawing the article.
    const call = await api(callURL(id));
    if (state.selected === id) { state.detailVersion = JSON.stringify(call); state.detail = call; }
  } catch (error) { checkbox.checked = !checkbox.checked; toast(error.message, true); }
  finally { checkbox.disabled = false; }
});
$("delete-dialog").addEventListener("close", async () => {
  if ($("delete-dialog").returnValue !== "delete") return;
  const id = state.selected;
  try {
    await api(callURL(id), { method: "DELETE", body: JSON.stringify({ confirmed: true }) });
    if (state.selected === id) { state.selected = null; state.detail = null; showView("home"); }
    toast("Call moved to the .trash folder"); await loadCalls();
  } catch (error) { toast(error.message, true); }
});

async function refreshStatus() {
  const status = await api("/api/status");
  state.status = status;
  renderUpdates(status.updates);
  for (const name of ["whisper", "ollama"]) renderDownload(name, status.downloads?.[name]);
  const label = status.recording ? t("Recording · {app}", { app: status.app_name }) : status.processing_count ? t("Processing") : t("Ready");
  $("session-status").textContent = label;
  $("header-status").textContent = label + (status.recording ? " " + duration(status.elapsed) : "");
  $("header-status").classList.toggle("recording", status.recording);
  $("header-status").classList.toggle("processing", !status.recording && status.processing_count > 0);
  document.querySelector(".session-card").classList.toggle("is-recording", status.recording);
  $("session-heading").textContent = status.recording ? status.app_name : t(status.processing_count ? "Creating your call notes" : "Your next conversation");
  $("last-event").textContent = t(status.last_event || "Ready for a call");
  $("recording-warning").textContent = status.warning || status.error || "";
  $("recording-warning").hidden = !status.warning && !status.error;
  if (status.warning) $("session-status").textContent += " · " + status.warning;
  $("session-status").classList.toggle("recording", status.recording);
  $("record-button").classList.toggle("recording", status.recording);
  $("record-label").textContent = t(status.recording ? "Stop" : "Start recording");
  $("record-button").setAttribute("aria-pressed", String(status.recording));
  $("timer").textContent = duration(status.elapsed);
  $("you-level").value = status.levels.you;
  $("them-level").value = status.levels.them;
  $("auto-detect").checked = status.auto_detect;
  $("auto-detect").disabled = status.recording || status.processing_count > 0;
  $("call-app").disabled = status.recording;
  $("model-chip").textContent = "Whisper: " + status.whisper_model;
  const pending = status.consent;
  $("consent-prompt").hidden = !pending;
  if (pending) $("consent-description").textContent = t("{caller} · {app}. {decision} in {n}s.", { caller: pending.caller, app: pending.app_id, decision: t(pending.default === "record" ? "Record" : "Skip"), n: Math.ceil(pending.remaining) });
  document.querySelectorAll("#home-apps input").forEach((field) => { field.disabled = status.recording; });
  if (status.error && status.error !== refreshStatus.lastError) { toast(status.error, true); refreshStatus.lastError = status.error; }
}
function renderUpdates(update) {
  if (!update) return;
  state.updates = update;
  const working = ["downloading", "verifying", "installing"].includes(update.state);
  const visible = !update.busy && (update.available || working || update.error);
  $("update-banner").hidden = !visible;
  $("app-version").textContent = update.current_version;
  $("update-last-checked").textContent = update.last_checked ? t("Last checked: {time}", { time: new Date(update.last_checked * 1000).toLocaleString(uiLanguage === "hi" ? "hi-IN" : undefined) }) : t("Last checked: Never");
  $("check-updates").disabled = update.state === "checking" || working;
  $("check-updates").textContent = t(update.state === "checking" ? "Checking…" : "Check now");
  $("update-check-status").textContent = update.state === "deferred" ? t("Update checks and installation will continue when CallScribe is idle.") : "";
  if (update.busy && $("update-notes-dialog").open) $("update-notes-dialog").close();
  if (!visible) return;
  const label = { downloading: "Downloading update…", verifying: "Verifying update…", installing: "Opening installer…" }[update.state] || "Update available";
  $("update-heading").textContent = t(label) + (update.version ? ` · ${update.version}` : "");
  $("update-message").textContent = update.error ? t(update.error) : update.state === "downloading" ? `${(update.completed / 1048576).toFixed(1)}${update.total ? ` / ${(update.total / 1048576).toFixed(1)}` : ""} MB` : "";
  $("update-message").hidden = !$("update-message").textContent;
  $("install-update").disabled = working || update.state === "checking";
  $("install-update").textContent = t("Update");
  $("update-notes").disabled = !update.version;
  $("update-banner").setAttribute("aria-busy", String(working));
  const bar = $("update-progress");
  bar.hidden = !working;
  bar.max = update.total || 1;
  if (update.total) bar.value = Math.min(update.completed, update.total); else bar.removeAttribute("value");
}
$("check-updates").addEventListener("click", async () => {
  $("check-updates").disabled = true;
  try { renderUpdates(await api("/api/updates/check", { method: "POST", body: "{}" })); }
  catch (error) { toast(error.message, true); }
  finally { await refreshStatus(); }
});
$("install-update").addEventListener("click", async () => {
  $("install-update").disabled = true;
  try { renderUpdates(await api("/api/updates/install", { method: "POST", body: "{}" })); }
  catch (error) { toast(error.message, true); }
});
$("update-notes").addEventListener("click", () => {
  if (!state.updates?.available || state.updates.busy) return;
  $("update-notes-heading").textContent = `${t("What's new")} · ${state.updates.version}`;
  // Release notes are untrusted text, just like saved transcripts.
  $("update-release-notes").textContent = state.updates.notes || t("No release notes provided.");
  $("update-notes-dialog").showModal();
});
function renderDownload(name, download) {
  const visible = download && download.status !== "idle";
  const busy = visible && ["checking", "downloading", "loading"].includes(download.status);
  $(`${name}-download`).hidden = !visible;
  $(`${name}-download`).setAttribute("aria-busy", String(Boolean(busy)));
  if (visible) {
    const completed = Math.max(0, download.completed || 0);
    const total = download.total;
    const amount = total ? (download.unit === "bytes" ? `${(completed / 1048576).toFixed(1)} / ${(total / 1048576).toFixed(1)} MB` : `${completed} / ${total} files`) : "";
    const message = uiLanguage === "hi" ? t(download.status === "error" ? "Could not complete this step. Check permissions, your connection and free disk space, then try again." : download.status === "ready" ? "Ready" : "Working…") : download.message;
    $(`${name}-download-text`).textContent = message + (amount && busy ? ` (${amount})` : "");
    const bar = $(`${name}-download-progress`);
    bar.hidden = !busy;
    bar.max = total || 1;
    if (total) bar.value = Math.min(completed, total); else bar.removeAttribute("value");
  }
  if (name === "ollama") $("ollama-pull").disabled = Boolean(busy) || !diagnostics.ollamaRunning;
}
$("record-button").addEventListener("click", async () => {
  if (state.busy) return;
  state.busy = true; $("record-button").disabled = true;
  try {
    const stop = state.status?.recording;
    await api(`/api/recording/${stop ? "stop" : "start"}`, { method: "POST", body: JSON.stringify(stop ? {} : { app_name: $("call-app").value }) });
    if (!stop) toast("Recording. Remember to tell the other person.");
    await refreshStatus(); await loadCalls();
  } catch (error) { toast(error.message, true); }
  finally { state.busy = false; $("record-button").disabled = false; }
});
$("auto-detect").addEventListener("change", async () => {
  const enabled = $("auto-detect").checked;
  $("auto-detect").disabled = true;
  try { await api("/api/settings", { method: "PATCH", body: JSON.stringify({ auto_detect: enabled }) }); toast(enabled ? "Auto-detect enabled" : "Auto-detect disabled"); }
  catch (error) { toast(error.message, true); }
  finally { await refreshStatus(); }
});

async function diagnostics() {
  const data = await api("/api/diagnostics");
  state.diagnostics = data;
  $("ollama-chip").textContent = "Ollama: " + t(data.ollama.status);
  $("ollama-chip").classList.toggle("available", data.ollama.status === "running");
  $("loopback-chip").textContent = t("System audio") + ": " + t(data.loopback.status === "found" ? "Available" : "Missing");
  $("loopback-chip").classList.toggle("available", data.loopback.status === "found");
  $("ollama-status").textContent = "Ollama: " + t(data.ollama.status);
  $("ollama-help").textContent = t(data.ollama.hint);
  diagnostics.ollamaRunning = data.ollama.status === "running";
  renderDownload("ollama", state.status?.downloads?.ollama);
  $("loopback-status").textContent = t(data.loopback.name) + ": " + t(data.loopback.status === "found" ? "Available" : "Missing");
  $("loopback-help").textContent = t(data.loopback.hint);
  $("blackhole-link").hidden = data.loopback.blackhole_required === false || !navigator.userAgent.includes("Mac");
  const hints = [];
  if (state.summaryProvider === "ollama" && (data.ollama.status !== "running" || !data.ollama.model_available)) hints.push("Local summaries need Ollama and the selected model. Your transcript is saved even when summaries are pending.");
  if (data.loopback.status === "missing") hints.push("Set up system audio in Settings to capture the other person's voice.");
  $("home-setup").textContent = hints.map((hint) => t(hint)).join(" ");
}
function providerHint() {
  const provider = $("summary_provider").value;
  $("provider-hint").textContent = t(provider === "none" ? "You can add summaries later in Settings. Skipping never sends transcript text to a provider." : provider === "claude" ? "Claude sends transcripts to Anthropic. Requires the claude extra and ANTHROPIC_API_KEY in your environment." : provider === "openai_compatible" ? "Cloud API sends transcript text to the server you choose. API keys stay in the OS credential store." : "Ollama keeps your summaries on this computer.");
  $("local-provider-fields").hidden = provider !== "ollama";
  $("cloud-provider-fields").hidden = provider !== "openai_compatible" && $("transcription_provider").value !== "cloud";
}
async function refreshPairing() {
  const pairing = await api("/api/pairing");
  $("pairing-ip").textContent = pairing.ip;
  $("pairing-port").textContent = pairing.port;
  $("pairing-address").textContent = pairing.address;
  $("pairing-token").textContent = pairing.token || "No token set";
  $("pairing-fingerprint").textContent = pairing.sha256;
  $("pairing-help").textContent = t(pairing.lan_enabled ? pairing.hint : "LAN access is unavailable. Connect to Wi-Fi and set [server] host to 0.0.0.0 in config.toml, then restart.");
  $("qr-error").hidden = true; $("pairing-qr").hidden = false;
  try {
    const qr = await mediaBlob("/api/pairing/qr?t=" + Date.now());
    if (state.qrURL) URL.revokeObjectURL(state.qrURL);
    state.qrURL = qr;
    $("pairing-qr").src = qr;
  } catch (_) { $("pairing-qr").hidden = true; $("qr-error").hidden = false; }
}
$("pairing-qr").addEventListener("error", () => { $("pairing-qr").hidden = true; $("qr-error").hidden = false; });
async function openSettings() {
  showView("settings");
  const result = await api("/api/settings");
  $("cloud_api_key").value = "";
  state.summaryProvider = result.settings.summary_provider;
  for (const [key, value] of Object.entries(result.settings)) {
    const field = $("settings-form").elements.namedItem(key);
    if (!field) continue;
    if (field.type === "checkbox") field.checked = value;
    else field.value = Array.isArray(value) ? value.join("\n") : value;
  }
  providerHint();
  state.uploadMaxMB = result.settings.upload_max_mb;
  $("settings-error").hidden = true;
  $("save-status").textContent = result.restart_required ? t("Restart CallScribe to use the saved port. Currently listening on {port}.", { port: result.active_port }) : "";
  $("cloud-status").textContent = t(result.settings.api_key_present ? "API key saved in the OS credential store." : "No API key saved for this server.");
  await Promise.all([diagnostics(), refreshPairing(), loadRules(), loadAudioDevices()]);
}
function encodeDevice(value) { return value === null || value === undefined ? "null" : JSON.stringify(value); }
function decodeDevice(value) { try { const parsed = JSON.parse(value); return parsed === null ? null : parsed; } catch (_) { return value; } }
async function loadAudioDevices() {
  const data = await api("/api/audio/devices");
  const select = $("mic_device");
  if (!select) return;
  select.innerHTML = `<option value="null">${uiText("Automatic (recommended)")}</option>` + data.devices.map((device) => `<option value="${escapeHTML(encodeDevice(device.id))}">${escapeHTML(device.name)}${device.bluetooth ? " · Bluetooth" : ""}</option>`).join("");
  select.value = encodeDevice(data.selected);
  if (![...select.options].some((option) => option.value === select.value)) select.value = "null";
}
$("settings-form").addEventListener("submit", async (event) => {
  event.preventDefault();
  const form = $("settings-form");
  $("settings-error").hidden = true;
  document.querySelectorAll("[data-error-for]").forEach((node) => { node.textContent = ""; });
  [...form.elements].forEach((field) => field.removeAttribute("aria-invalid"));
  $("save-settings").disabled = true; $("save-status").textContent = t("Saving…");
  const values = {};
  for (const key of ["model", "ollama_model", "summary_provider", "openai_base_url", "openai_model", "openai_transcription_model", "transcription_provider", "language", "call_notes_dir", "upload_token"]) values[key] = form.elements.namedItem(key).value;
  values.mic_device = decodeDevice(form.elements.namedItem("mic_device").value);
  values.watch_folders = form.elements.watch_folders.value.split("\n").map((path) => path.trim()).filter(Boolean);
  values.server_port = Number(form.elements.server_port.value);
  values.auto_detect = form.elements.auto_detect.checked;
  values.auto_update_check = form.elements.auto_update_check.checked;
  for (const key of ["upload_max_mb", "upload_rate_per_minute", "audio_retention_days"]) values[key] = Number(form.elements.namedItem(key).value);
  try {
    if ($("cloud_api_key").value) await testCloudConnection();
    const result = await api("/api/settings", { method: "PUT", body: JSON.stringify(values) });
    state.summaryProvider = result.settings.summary_provider;
    $("save-status").textContent = result.restart_required ? t("Saved. Restart CallScribe to use port {port}. Current port: {active}.", { port: values.server_port, active: result.active_port }) : t("Settings saved.");
    $("cloud_api_key").value = "";
    await Promise.all([refreshStatus(), loadCalls(), diagnostics(), refreshPairing(), loadAudioDevices()]);
  } catch (error) {
    $("save-status").textContent = "";
    $("settings-error").textContent = t(error.message);
    $("settings-error").hidden = false;
    for (const [key, message] of Object.entries(error.fields || {})) {
      const field = form.elements.namedItem(key); if (field) field.setAttribute("aria-invalid", "true");
      const hint = document.querySelector(`[data-error-for="${CSS.escape(key)}"]`); if (hint) { hint.textContent = t(message); hint.id = `error-${key}`; field?.setAttribute("aria-describedby", hint.id); }
    }
    $("settings-error").focus();
  } finally { $("save-settings").disabled = false; }
});

async function importFiles(files) {
  const supported = /\.(wav|m4a|mp3|ogg|aac|amr)$/i;
  for (const file of files) {
    if (!supported.test(file.name)) { toast(`Unsupported file: ${file.name}. Choose WAV, M4A, MP3, OGG, AAC or AMR.`, true); continue; }
    if (!file.size || file.size > state.uploadMaxMB * 1024 * 1024) { toast(`Choose a non-empty audio file up to ${state.uploadMaxMB} MB.`, true); continue; }
    const data = new FormData(); data.append("file", file);
    toast(`Importing ${file.name}…`);
    try { const result = await api("/api/import", { method: "POST", body: data }); await loadCalls(); await selectCall(result.id); toast("Audio imported. Creating your call notes…"); }
    catch (error) { toast(error.message, true); }
  }
}
$("audio-file").addEventListener("change", async (event) => { await importFiles(event.target.files); event.target.value = ""; });
for (const id of ["import-button", "home-import"]) $(id).addEventListener("click", () => $("audio-file").click());
let dragDepth = 0;
document.addEventListener("dragenter", (event) => { if (event.dataTransfer?.types.includes("Files")) { event.preventDefault(); dragDepth++; $("drop-overlay").hidden = false; } });
document.addEventListener("dragover", (event) => { if (event.dataTransfer?.types.includes("Files")) { event.preventDefault(); event.dataTransfer.dropEffect = "copy"; } });
document.addEventListener("dragleave", (event) => { event.preventDefault(); if (--dragDepth <= 0) { dragDepth = 0; $("drop-overlay").hidden = true; } });
document.addEventListener("drop", (event) => { event.preventDefault(); dragDepth = 0; $("drop-overlay").hidden = true; if (event.dataTransfer?.files.length) importFiles(event.dataTransfer.files); });
window.addEventListener("blur", () => { dragDepth = 0; $("drop-overlay").hidden = true; });
$("calls").addEventListener("click", (event) => { const row = event.target.closest(".call-row"); if (row) selectCall(row.dataset.id).catch((error) => toast(error.message, true)); });
$("search").addEventListener("input", () => { clearTimeout(loadCalls.timeout); loadCalls.timeout = setTimeout(() => loadCalls().catch((error) => toast(error.message, true)), 180); });
$("home-button").addEventListener("click", () => showView("home"));
$("settings-close").addEventListener("click", () => { if (state.selected) selectCall(state.selected).catch((error) => toast(error.message, true)); else showView("home"); });
for (const id of ["settings-button", "ollama-chip", "loopback-chip"]) $(id).addEventListener("click", () => openSettings().catch((error) => toast(error.message, true)));
$("summary_provider").addEventListener("change", providerHint);
$("transcription_provider").addEventListener("change", providerHint);
$("refresh-mics").addEventListener("click", () => loadAudioDevices().catch((error) => toast(error.message, true)));
$("test-mic").addEventListener("click", async () => {
  try {
    await api("/api/setup", { method: "POST", body: JSON.stringify({ action: "task", kind: "microphone", mic_device: decodeDevice($("mic_device").value) }) });
    $("mic-test-status").textContent = t("Speak now. The meter is live for 8 seconds; no audio is saved.");
  } catch (error) { $("mic-test-status").textContent = t(error.message); }
});
async function testCloudConnection(prefix = "") {
  const field = (name) => $(prefix + name);
  const status = field("cloud-status");
  const key = field("cloud_api_key");
  status.textContent = t("Testing connection and optional transcription support…");
  try {
    const result = await api("/api/cloud/test", { method: "POST", body: JSON.stringify({ base_url: field("openai_base_url").value, model: field("openai_model").value, transcription_model: field("openai_transcription_model")?.value || "whisper-1", api_key: key.value }) });
    state.cloudVerified = field("openai_base_url").value.trim().replace(/\/$/, "") + "|" + field("openai_model").value.trim();
    if (prefix && typeof renderSetupChecklist === "function") renderSetupChecklist();
    status.textContent = t("Connected.") + " " + (result.saved ? t("API key saved in the OS credential store.") + " " : "") + t(result.transcription_supported ? "Cloud transcription is available for the tested model." : "Cloud transcription was not verified; use Local Whisper or try another transcription model.");
    return result;
  } catch (error) { status.textContent = t(error.message); throw error; }
  finally { key.value = ""; }
}
$("test-cloud").addEventListener("click", async () => {
  const button = $("test-cloud"); button.disabled = true;
  try {
    await testCloudConnection();
  } catch (_) { /* The field status contains the safe API error. */ }
  finally { button.disabled = false; }
});
$("remove-cloud-key").addEventListener("click", async () => {
  try { await api("/api/cloud/key", { method: "DELETE", body: JSON.stringify({ base_url: $("openai_base_url").value }) }); state.cloudVerified = null; $("cloud_api_key").value = ""; $("cloud-status").textContent = t("Cloud API key removed from the OS credential store."); }
  catch (error) { $("cloud-status").textContent = t(error.message); }
});
$("check-status").addEventListener("click", async () => { $("check-status").disabled = true; try { await diagnostics(); } catch (error) { toast(error.message, true); } finally { $("check-status").disabled = false; } });
$("ollama-pull").addEventListener("click", async () => {
  $("ollama-pull").disabled = true;
  try {
    const download = await api("/api/models/ollama/pull", { method: "POST", body: "{}" });
    renderDownload("ollama", download);
    await refreshStatus();
  } catch (error) { toast(error.message, true); $("ollama-pull").disabled = !diagnostics.ollamaRunning; }
});
$("regenerate-token").addEventListener("click", async () => {
  $("regenerate-token").disabled = true;
  try {
    const data = await api("/api/settings/token/regenerate", { method: "POST" });
    $("upload_token").value = data.settings.upload_token;
    await refreshPairing();
    toast("Phone token regenerated. Scan the new QR to reconnect your phone.");
  } catch (error) { toast(error.message, true); }
  finally { $("regenerate-token").disabled = false; }
});

function permissionHint() {
  $("caller-permission").hidden = !navigator.userAgent.includes("Mac") || ($("rule-mode").value === "everyone" && $("record-unknown").checked);
}
function renderRules() {
  const rules = state.rules;
  for (const container of ["home-apps", "settings-apps"]) {
    $(container).innerHTML = state.apps.map((app) => `<label><input type="checkbox" ${container === "settings-apps" ? 'form="rules-form"' : ""} value="${escapeHTML(app.id)}" ${rules.apps.includes(app.id) ? "checked" : ""}>${escapeHTML(t(app.label))}</label>`).join("");
  }
  $("rule-mode").value = rules.mode;
  $("record-unknown").checked = rules.record_unknown;
  $("rule-entries").value = rules.entries.map((entry) => [entry.name, entry.number].filter(Boolean).join(" | ")).join("\n");
  $("country-code").value = rules.default_country_code;
  $("ask-seconds").value = rules.ask_seconds;
  $("ask-default").value = rules.ask_default;
  $("home-rules").textContent = t("Contact mode: {mode}. Unknown callers: {unknown}.", { mode: $("rule-mode").selectedOptions[0].textContent, unknown: t(rules.record_unknown ? "allowed by mode" : "skipped") });
  permissionHint();
}
async function loadRules() {
  const data = await api("/api/rules");
  state.rules = data.rules; state.apps = data.apps;
  renderRules();
}
$("home-apps").addEventListener("change", async () => {
  const apps = [...$("home-apps").querySelectorAll("input:checked")].map((field) => field.value);
  $("home-apps").querySelectorAll("input").forEach((field) => { field.disabled = true; });
  try { const data = await api("/api/rules", { method: "PATCH", body: JSON.stringify({ apps }) }); state.rules = data.rules; renderRules(); toast("Selected calling apps saved"); }
  catch (error) { toast(error.message, true); renderRules(); }
});
$("rules-form").addEventListener("submit", async (event) => {
  event.preventDefault();
  $("save-rules").disabled = true; $("rules-error").hidden = true; $("rules-save-status").textContent = t("Saving…");
  const entries = $("rule-entries").value.split("\n").map((line) => line.trim()).filter(Boolean).map((line) => {
    if (line.includes("|")) { const [name, number] = line.split("|").map((value) => value.trim()); return { name, number }; }
    return /^[+\d\s()./\-]+$/.test(line) ? { number: line } : { name: line };
  });
  const rules = { apps: [...$("settings-apps").querySelectorAll("input:checked")].map((field) => field.value), mode: $("rule-mode").value, record_unknown: $("record-unknown").checked, entries,
    default_country_code: $("country-code").value, ask_seconds: Number($("ask-seconds").value), ask_default: $("ask-default").value };
  try { const data = await api("/api/rules", { method: "PUT", body: JSON.stringify(rules) }); state.rules = data.rules; renderRules(); $("rules-save-status").textContent = t("Recording rules saved."); }
  catch (error) { $("rules-error").textContent = t(error.message); $("rules-error").hidden = false; $("rules-save-status").textContent = ""; }
  finally { $("save-rules").disabled = false; }
});
for (const id of ["rule-mode", "record-unknown"]) $(id).addEventListener("change", permissionHint);
$("edit-rules").addEventListener("click", () => openSettings().then(() => $("rule-mode").focus()).catch((error) => toast(error.message, true)));
$("request-screen-permission").addEventListener("click", async () => {
  try { const data = await api("/api/permissions/screen-recording", { method: "POST" }); $("permission-status").textContent = data.granted ? "Caller title access is enabled." : "Allow CallScribe in System Settings → Privacy & Security → Screen Recording, then reopen the app. Unknown-caller rules apply until access is available."; }
  catch (error) { $("permission-status").textContent = error.message; }
});
for (const decision of ["record", "skip"]) $("consent-" + decision).addEventListener("click", async () => {
  const pending = state.status?.consent;
  if (!pending) return;
  try { await api("/api/consent", { method: "POST", body: JSON.stringify({ id: pending.id, decision }) }); await refreshStatus(); }
  catch (error) { toast(error.message, true); }
});
document.addEventListener("keydown", (event) => { if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === "f") { event.preventDefault(); $("search").focus(); } });
// Keep the native host's Tab loop from taking focus out of a modal on WebKit.
// Native <dialog> still provides inert background content and Escape handling.
document.addEventListener("keydown", (event) => {
  if (event.key !== "Tab") return;
  const dialog = document.querySelector("dialog[open]");
  if (!dialog) return;
  const fields = [...dialog.querySelectorAll('button, input, select, textarea, a[href], [tabindex]')]
    .filter((field) => !field.disabled && field.tabIndex >= 0 && field.getClientRects().length);
  if (!fields.length) { event.preventDefault(); dialog.focus(); return; }
  const index = fields.indexOf(document.activeElement);
  if (event.shiftKey ? index <= 0 : index < 0 || index === fields.length - 1) {
    event.preventDefault(); fields[event.shiftKey ? fields.length - 1 : 0].focus();
  }
});

async function pollStatus() {
  try { await refreshStatus(); } catch (_) { $("session-status").textContent = t("Connection lost. Restart CallScribe to reconnect."); $("header-status").textContent = t("Connection lost"); }
  setTimeout(pollStatus, document.hidden ? 2000 : 300);
}
async function pollLibrary() {
  try { await loadCalls(); await refreshDetail(); } catch (error) { if (state.view === "detail") toast(error.message, true); }
  setTimeout(pollLibrary, document.hidden ? 5000 : 2000);
}
async function pollDiagnostics() {
  try { await diagnostics(); } catch (_) { $("ollama-chip").textContent = t("Setup check unavailable"); }
  setTimeout(pollDiagnostics, 15000);
}
loadRules().catch((error) => toast(error.message, true));
api("/api/settings").then((data) => { state.uploadMaxMB = data.settings.upload_max_mb; state.summaryProvider = data.settings.summary_provider; }).catch(() => {});
pollStatus(); pollLibrary(); pollDiagnostics();
window.addEventListener("callscribe-language", () => {
  state.callsVersion = "";
  state.detailVersion = "";
  loadCalls().then(() => refreshDetail()).catch(() => {});
  if (state.rules) renderRules();
  if (state.view === "settings") providerHint();
  refreshStatus().catch(() => {});
  diagnostics().catch(() => {});
});
