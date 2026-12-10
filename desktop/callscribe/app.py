"""pywebview entry point; optional imports keep headless servers lightweight."""

from __future__ import annotations

import threading
from typing import Any

from .config import Config
from .tray import TrayApp


def run_app(config: Config | None = None, *, show: bool = True, headless: bool = False,
            check: bool = False, application: TrayApp | None = None) -> None:
    webview: Any = None
    if not headless:
        try:
            import webview
        except ImportError as exc:
            raise RuntimeError("Install window dependencies with: pip install 'callscribe[ui]'") from exc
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
        app.window = webview.create_window("CallScribe", url, width=1180, height=800,
                                           min_size=(720, 520), hidden=not show,
                                           background_color="#f6f8fb", text_select=True)

        def on_closing() -> bool:
            if app._quitting:
                return True
            app.window.hide()
            return False

        app.window.events.closing += on_closing
        # Cocoa and WinForms both need the main thread. pystray's detached
        # integration shares that native event loop with pywebview.
        app._icon.run_detached()
        webview.start(private_mode=True)
    finally:
        if app._icon:
            app._icon.stop()
        app.shutdown()


__all__ = ["run_app"]
