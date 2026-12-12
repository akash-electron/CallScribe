# Announcements

The feed lives in the public **akash-electron/CallScribe-releases** repository at
`news/news.json`. This source repository intentionally has no `news/` directory.
The app reads:

`https://raw.githubusercontent.com/akash-electron/CallScribe-releases/main/news/news.json`

To publish an announcement, edit `news/news.json` **in the releases repository**,
append an item with a new permanent ID, and push that repository's `main` branch.
Keep older IDs stable. Use an ISO calendar date and an HTTPS destination:

```json
[
  {
    "id": "welcome-2026-12",
    "date": "2026-12-12",
    "title_en": "Welcome to CallScribe",
    "title_hi": "CallScribe में आपका स्वागत है",
    "body_en": "News about new apps and projects from Electron will appear here.",
    "body_hi": "Electron के नए ऐप और प्रोजेक्ट की खबरें यहाँ आएँगी।",
    "url": "https://github.com/akash-electron/CallScribe-releases"
  }
]
```

This is a schema example, not a replacement for the existing public feed. No
announcement was published as part of this Android change.

The daily release worker also checks the feed. App opens request checks throttled
to one HTTP attempt per six hours across restarts and failures. Checks and alerts
defer during calls/audio tests. The fixed HTTPS request sends no user identifiers,
recordings, contacts or analytics; redirects are refused. The feed is capped at
512 KiB/200 items. Bad JSON, duplicate IDs, missing translations, invalid dates or
non-HTTPS links keep the last good cache intact. Each notified ID is retained
privately to prevent duplicates. The list is in **Settings → About → News from
Electron**. The Android channel and Settings switch control alerts independently
of the list. Firebase/FCM is not used.
