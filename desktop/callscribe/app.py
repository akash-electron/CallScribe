"""pywebview entry point; optional imports keep headless servers lightweight."""

from __future__ import annotations

import threading
from pathlib import Path
from typing import Any

from .config import Config
from .single_instance import SingleInstance
from .tray import TrayApp


def run_app(config: Config | None = None, *, show: bool = True, headless: bool = False,
            check: bool = False, application: TrayApp | None = None, qa_output: Path | None = None) -> None:
    webview: Any = None
    if not headless:
        try:
            import webview
        except ImportError as exc:
            raise RuntimeError("Install window dependencies with: pip install 'callscribe[ui]'") from exc
    instance = None
    if not headless and not check:
        config = application.config if application else config or Config.load()
        instance = SingleInstance(config.config_path)
        if not instance.acquire():
            return
    app = application or TrayApp(config)
    try:
        if not headless:
            app.create_icon()
        app.start_services(watch=not check, auto_detect=not check)
        url = f"http://127.0.0.1:{app.http_server.server_port}"
        if headless:
            print(f"CallScribe app server ready: {url}", flush=True)
            if not check:
                threading.Event().wait()
            return
        app.window = webview.create_window("CallScribe", url + "#ui=" + app.http_server.ui_secret, width=1180, height=800,
                                           min_size=(720, 520), hidden=not (show or not app.config.setup_complete),
                                           background_color="#0B0B0C", text_select=True)

        def on_closing() -> bool:
            if app._quitting:
                return True
            app.window.hide()
            return False

        app.window.events.closing += on_closing
        if instance:
            instance.listen(app.open_window)
        # Cocoa and WinForms both need the main thread. pystray's detached
        # integration shares that native event loop with pywebview.
        app._icon.run_detached()
        if not check:
            app.http_server.updates.start()
        if check:
            errors: list[str] = []

            def check_window() -> None:
                try:
                    if not app.window.events.loaded.wait(30):
                        raise RuntimeError("The desktop window did not finish loading.")
                    # evaluate_js wraps scripts in eval(), which our CSP blocks.
                    # run_js uses the native renderer directly, preserving CSP.
                    loaded = app.window.run_js(
                        "(document.title === 'CallScribe' && Boolean(document.querySelector('#record-button'))"
                        " && Boolean(document.querySelector('#settings-form')) && typeof api === 'function'"
                        " && Boolean(document.querySelector('#setup-dialog')) && typeof openSetup === 'function' && typeof t === 'function')"
                        " ? 'callscribe-window-ready' : 'callscribe-window-error'")
                    if loaded != "callscribe-window-ready":
                        raise RuntimeError("The desktop window did not load its bundled UI.")
                    if qa_output:
                        from .ui_qa import run_window_qa

                        run_window_qa(app, qa_output)
                    print("CallScribe window check passed", flush=True)
                except Exception as exc:
                    errors.append(str(exc))
                finally:
                    app.quit()

            webview.start(check_window, private_mode=True)
            if errors:
                raise RuntimeError(errors[0])
        else:
            webview.start(private_mode=True)
    finally:
        if app._icon:
            app._icon.stop()
        app.shutdown()


__all__ = ["run_app"]
