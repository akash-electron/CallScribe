"""Fixed native WebKit QA for the isolated CLI --check, never a running instance.

No external scripts, new control endpoints or browser debugging ports are used.
Screenshots come from this window's WKWebView, not the owner's desktop.
"""

from __future__ import annotations

import json
from pathlib import Path
import threading
import time
import wave


def run_window_qa(app, output: Path) -> None:
    from AppKit import NSAppearance, NSAppearanceNameDarkAqua, NSAppearanceNameAqua, NSBitmapImageRep, NSPNGFileType, NSEvent, NSKeyDown
    from PyObjCTools import AppHelper
    from webview.platforms.cocoa import BrowserView
    from WebKit import WKSnapshotConfiguration

    output = output.resolve()
    output.mkdir(parents=True, exist_ok=True)
    window = app.window
    native = BrowserView.instances[window.uid]
    results = []

    def js(expression):
        value = window.run_js("JSON.stringify(" + expression + ")")
        return json.loads(value) if value is not None else None

    def wait(expression, timeout=20):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            if js(expression):
                return
            threading.Event().wait(0.1)
        raise RuntimeError("Native UI QA timed out: " + expression)

    def action(script):
        window.run_js("window.__qaDone = false; window.__qaError = ''; (async () => {" + script +
                      "})().then(() => { window.__qaDone = true; }).catch(e => { window.__qaError = String(e); window.__qaDone = true; });")
        wait("window.__qaDone === true")
        error = js("window.__qaError")
        if error:
            raise RuntimeError(error)

    def appearance(name):
        complete = threading.Event()
        def apply():
            native.window.setAppearance_(NSAppearance.appearanceNamed_(name))
            complete.set()
        AppHelper.callAfter(apply)
        if not complete.wait(5):
            raise RuntimeError("Native appearance change timed out")
        wait("matchMedia('(prefers-color-scheme: light)').matches === " + ("true" if name == NSAppearanceNameAqua else "false"))

    def screenshot(name):
        # WKSnapshotConfiguration waits for the native paint. Background windows
        # may throttle requestAnimationFrame indefinitely; do not use it as a QA
        # clock. Font readiness still covers Devanagari glyph fallback.
        action("await document.fonts.ready; getComputedStyle(document.body).backgroundColor; for (const animation of document.getAnimations()) { if (animation.effect?.getComputedTiming().endTime !== Infinity) animation.finish(); }")
        complete, errors = threading.Event(), []
        path = output / (name + ".png")
        def take():
            def save(image, error):
                try:
                    if error or image is None:
                        raise RuntimeError("WKWebView snapshot failed")
                    bitmap = NSBitmapImageRep.imageRepWithData_(image.TIFFRepresentation())
                    data = bitmap.representationUsingType_properties_(NSPNGFileType, {})
                    if not data.writeToFile_atomically_(str(path), True):
                        raise RuntimeError("Could not save native UI snapshot")
                except Exception as exc:
                    errors.append(str(exc))
                finally:
                    complete.set()
            snapshot = WKSnapshotConfiguration.alloc().init()
            snapshot.setAfterScreenUpdates_(True)
            native.webview.takeSnapshotWithConfiguration_completionHandler_(snapshot, save)
        AppHelper.callAfter(take)
        if not complete.wait(15) or errors:
            raise RuntimeError("; ".join(errors) or "Native snapshot timed out")
        results.append({"check": name, "result": "PASS", "screenshot": path.name})

    def assert_ui(expression, description):
        if not js(expression):
            focus = js("({id:document.activeElement?.id,tag:document.activeElement?.tagName,modal:$('setup-dialog').open})")
            raise RuntimeError("Native UI QA failed: " + description + "; focus=" + json.dumps(focus))
        results.append({"check": description, "result": "PASS"})

    def key(characters, code):
        complete = threading.Event()
        before = js("window.__qaKeys")
        def send():
            event = NSEvent.keyEventWithType_location_modifierFlags_timestamp_windowNumber_context_characters_charactersIgnoringModifiers_isARepeat_keyCode_(
                NSKeyDown, (0, 0), 0, 0, native.window.windowNumber(), None, characters, characters, False, code)
            native.window.sendEvent_(event)
            complete.set()
        AppHelper.callAfter(send)
        if not complete.wait(5):
            raise RuntimeError("Native keyboard event timed out")
        wait("window.__qaKeys > " + str(before))

    # A real note and WAV use the production repository, API, parser and player.
    # Only this --check's temporary config is changed.
    assert app.config.server_host == "127.0.0.1" and app.config.server_port == 0
    assert app.http_server.server_port != 8765 and app.http_server.phone_port != 8765
    app.config.server_port = app.http_server.phone_port
    app.config.save()
    note = app.config.call_notes_dir / "2026-12-11_14-40_WhatsApp.md"
    note.write_text("""# Priya · Release review

## Summary

## Short summary
Review the CallScribe release with Priya. Keep the Friday deadline.

## What I was asked to do
- Send the Mac build for review.

## Action items with owner and deadline
- [ ] Send the build — Owner: You; Deadline: Friday.
- [x] Review the scope — Owner: Priya; Deadline: 12 December.

## Decisions
- Ship after the audio check.

## Important names, numbers, dates, amounts
- Priya, Friday, 12 December, ₹2,000.

## Open questions and follow-ups
- Confirm the launch time.

## Full transcript

[00:00] You: Haan, Friday tak build bhej dunga.
[00:02] Them: Please keep the complete transcript. नमस्ते!
[00:04] You: I'll send the Mac build after the audio check.
""", encoding="utf-8")
    with wave.open(str(note.with_suffix(".wav")), "wb") as audio:
        audio.setnchannels(1); audio.setsampwidth(2); audio.setframerate(16000)
        audio.writeframes(b"\0\0" * 96000)
    try:
        wait("typeof setupState !== 'undefined' && setupState && $('setup-dialog').open")
        appearance(NSAppearanceNameDarkAqua)
        window.run_js("window.__qaErrors = []; window.__qaErrorToasts = []; window.__qaKeys = 0; document.addEventListener('keydown', () => window.__qaKeys++); const __qaToast = toast; toast = (message, error=false) => { if(error) window.__qaErrorToasts.push(String(message)); __qaToast(message,error); }; window.addEventListener('error', e => window.__qaErrors.push(e.message)); window.addEventListener('unhandledrejection', e => window.__qaErrors.push(String(e.reason)));")
        for language in ("en", "hi"):
            action("await openSetup(true); await setupAction({action:'language',language:" + json.dumps(language) + "});")
            for index, step in enumerate(("language", "microphone", "system", "whisper", "ollama", "test")):
                wait("setupState.step === " + json.dumps(step) + " && !setupPending")
                assert_ui("document.querySelectorAll('#setup-checklist li').length === 5 && $('setup-progress').value === 0", "Unverified navigation never increments completed checks: " + language + "/" + step)
                screenshot("wizard-" + language + "-" + str(index + 1) + "-" + step)
                window.run_js("$('setup-" + ("next" if step == "language" else "skip") + "').click()")
                if step == "test":
                    wait("!$('setup-dialog').open")
                else:
                    wait("setupState.step !== " + json.dumps(step) + " && !setupPending")
            action("await openSettings();")
            window.run_js("$('model').value = 'small'; $('language').value = 'hi'; $('settings-form').requestSubmit();")
            wait("!$('save-settings').disabled && $('save-status').textContent.length > 0")
            assert_ui("$('settings-error').hidden", "Settings save succeeds: " + language)
            action("await openSettings();")
            assert_ui("$('model').value === 'small' && $('language').value === 'hi'", "Settings survive API reload: " + language)
            screenshot("settings-" + language)
            for section in ("transcription", "summary", "phone", "privacy", "about"):
                window.run_js("$('settings-" + section + "').scrollIntoView({block:'start'});")
                screenshot("settings-" + language + "-" + section)
            # Both provider forms must be navigable and translated, even when
            # no optional provider is configured in the empty HOME.
            window.run_js("$('summary_provider').value='openai_compatible'; providerHint(); $('settings-summary').scrollIntoView({block:'start'});")
            assert_ui("!$('cloud-provider-fields').hidden && $('local-provider-fields').hidden && $('cloud_api_key').type==='password'", "Cloud provider reveals keychain/Test connection controls: " + language)
            screenshot("settings-" + language + "-cloud")
            action("await loadCalls();")
            window.run_js("document.querySelector('.call-row').click()")
            wait("state.view === 'detail' && document.querySelectorAll('.summary-section').length === 6 && $('call-audio')?.readyState > 0")
            assert_ui("document.querySelectorAll('[data-action-index]').length === 2 && document.querySelectorAll('.transcript-line').length === 3", "Fixture summary, action items, speakers and player render: " + language)
            screenshot("note-" + language)
            window.run_js("document.querySelector('[data-action-index=\"0\"]').click()")
            wait("!document.querySelector('[data-action-index=\"0\"]').disabled")
            action("state.detailVersion=''; await refreshDetail();")
            assert_ui("document.querySelector('[data-action-index=\"0\"]').checked === " + ("true" if language == "en" else "false"), "Action checkbox persists: " + language)
            window.run_js("document.querySelector('.transcript-line[data-seek=\"2\"]').click()")
            wait("$('call-audio').currentTime >= 2")
            window.run_js("$('call-audio').pause(); $('main').scrollTop = $('main').scrollHeight;")
            screenshot("transcript-" + language)
        window.run_js("document.dispatchEvent(new KeyboardEvent('keydown', {key:'f',metaKey:true,bubbles:true,cancelable:true}))")
        assert_ui("document.activeElement === $('search')", "Cmd+F focuses call search")
        action("setLanguage('en'); showView('home');")
        screenshot("home-dark")
        # Exercise the UI's recording/processing states without presenting a
        # synthetic level as a successful hardware recording. Hardware QA is a
        # separate, real-device check recorded in QA-REPORT.md.
        action("window.__qaRealApi = api; window.__qaStatus = {...state.status,recording:true,app_name:'WhatsApp',elapsed:134,levels:{you:.3,them:.2},processing_count:0,warning:null,error:null}; api = async (path,options) => path === '/api/status' ? window.__qaStatus : window.__qaRealApi(path,options); await refreshStatus();")
        assert_ui("$('header-status').textContent.includes('WhatsApp 02:14') && $('record-label').textContent === 'Stop' && $('you-level').value > 0 && $('them-level').value > 0", "Synthetic recording status renders app, timer, live meters and Stop")
        screenshot("recording-state-fixture")
        action("window.__qaStatus = {...window.__qaStatus,recording:false,processing_count:1}; await refreshStatus();")
        assert_ui("$('header-status').textContent === 'Processing'", "Synthetic processing status renders Processing")
        screenshot("processing-state-fixture")
        action("api = window.__qaRealApi; await refreshStatus();")
        appearance(NSAppearanceNameAqua)
        assert_ui("getComputedStyle(document.documentElement).getPropertyValue('--canvas').trim() === '#F6F6F7'", "Light appearance follows native window appearance")
        screenshot("home-light")
        action("await selectCall(" + json.dumps(note.stem) + ");")
        screenshot("note-light")
        window.resize(720, 520)
        wait("innerWidth <= 720")
        action("await openSetup(true);")
        assert_ui("document.documentElement.scrollWidth <= innerWidth && $('setup-dialog').scrollWidth <= $('setup-dialog').clientWidth", "Minimum window size has no horizontal overflow")
        screenshot("wizard-minimum-size")
        window.run_js("$('setup-next').focus();")
        for _ in range(8):
            key("\t", 48)
            assert_ui("$('setup-dialog').contains(document.activeElement)", "Native Tab stays inside the modal")
        screenshot("keyboard-focus")
        key("\x1b", 53)
        wait("!$('setup-dialog').open")
        results.append({"check": "Native Escape closes the setup dialog", "result": "PASS"})
        assert_ui("window.__qaErrors.length === 0", "No JavaScript errors or unhandled rejections")
        assert_ui("window.__qaErrorToasts.length === 0", "No error toasts during native navigation or playback")
        _check_microphone(output)
        print("CallScribe native UI QA passed", flush=True)
    except Exception as exc:
        results.append({"check": "native UI", "result": "FAIL", "error": str(exc)})
        raise
    finally:
        (output / "native-ui.json").write_text(json.dumps({"isolated": True, "ui_port": app.http_server.server_port, "phone_port": app.http_server.phone_port, "ports_exclude_8765": True, "results": results}, indent=2) + "\n")


def _check_microphone(output: Path) -> None:
    """Check the packaged process's own TCC identity, independent of Python.app.

    Device-open calls can block inside CoreAudio awaiting access. Record that
    failure separately and let this isolated app exit; never restart the system
    audio service or change permissions on the user's behalf.
    """
    from .audio import _SoundDeviceCapture, _WavSink

    done = threading.Event()
    result = {"check": "Packaged microphone open and simulated device change", "result": "FAIL"}
    def capture():
        sink = _WavSink(output / "microphone.wav", 16000)
        mic = _SoundDeviceCapture(sink, None, 16000)
        try:
            mic.start()
            threading.Event().wait(1)
            before, count = sink._frames, mic.reopen_count
            with mic._lock:
                mic._opened_signature = ("qa-device-change",)
                mic._last_attempt = 0
                mic._check_device()
            threading.Event().wait(1)
            recovered = mic.reopen_count > count and mic.stream is not None and mic.stream.active and sink._frames > before
            result.update(result="PASS" if recovered else "FAIL", frames_before=before, frames_after=sink._frames,
                          reopens=mic.reopen_count-count)
        except Exception as exc:
            result.update(error=type(exc).__name__, message=str(exc))
        finally:
            mic.stop()
            sink.close()
            done.set()
    threading.Thread(target=capture, name="callscribe-qa-microphone", daemon=True).start()
    if not done.wait(20):
        result.update(error="CoreAudio microphone open/recovery exceeded 20 seconds; permission or device access requires a manual check.")
    (output / "microphone-qa.json").write_text(json.dumps(result, indent=2) + "\n")
    print("CallScribe packaged microphone QA: " + result["result"], flush=True)
