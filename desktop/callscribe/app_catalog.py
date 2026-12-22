"""Stable app IDs and explicit OS process / microphone-registry aliases."""

from dataclasses import dataclass
import re
import unicodedata


@dataclass(frozen=True)
class CallApp:
    id: str
    label: str
    mac: tuple[str, ...]
    windows: tuple[str, ...]
    registry_prefixes: tuple[str, ...] = ()


APPS = (
    CallApp("whatsapp", "WhatsApp Desktop", ("WhatsApp",), ("WhatsApp.exe", "WhatsApp.Root.exe"), ("5319275A.WhatsAppDesktop_", "5319275A.WhatsApp_")),
    CallApp("meet", "Google Meet", ("Google Chrome", "Microsoft Edge", "Safari", "Arc", "Firefox"),
            ("chrome.exe", "msedge.exe", "safari.exe", "arc.exe", "firefox.exe")),
    CallApp("zoom", "Zoom", ("zoom.us", "Zoom", "CptHost"), ("Zoom.exe", "CptHost.exe")),
    CallApp("teams", "Microsoft Teams", ("Microsoft Teams", "Microsoft Teams (work or school)", "MSTeams"),
            ("Teams.exe", "ms-teams.exe"), ("MSTeams_", "MicrosoftTeams_")),
    CallApp("facetime", "FaceTime", ("FaceTime",), ()),
    CallApp("slack", "Slack", ("Slack",), ("slack.exe",), ("91750D7E.Slack_",)),
    CallApp("telegram", "Telegram", ("Telegram", "Telegram Desktop"), ("Telegram.exe",), ("TelegramMessengerLLP.TelegramDesktop_",)),
    CallApp("discord", "Discord", ("Discord", "Discord PTB", "Discord Canary"), ("Discord.exe", "DiscordPTB.exe", "DiscordCanary.exe")),
    CallApp("other", "Other app (manual record only)", (), ()),
)
APP_IDS = frozenset(app.id for app in APPS)
DEFAULT_APPS = tuple(app.id for app in APPS if app.id != "other")


def app_for_process(process: str, system: str) -> CallApp | None:
    # WhatsApp for Mac calls itself "\u200eWhatsApp", with an invisible direction mark.
    visible = "".join(char for char in process if unicodedata.category(char) != "Cf")
    basename = re.split(r"[\\/#]", visible)[-1].casefold()
    for app in APPS:
        aliases = app.mac if system == "Darwin" else app.windows
        if basename in {name.casefold() for name in aliases}:
            return app
        if system == "Windows" and any(basename.startswith(prefix.casefold()) for prefix in app.registry_prefixes):
            return app
    return None


def app_label(app_id: str) -> str:
    return next((app.label for app in APPS if app.id == app_id), "Call")
