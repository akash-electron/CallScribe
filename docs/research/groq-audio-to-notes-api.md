# Free API for Audio Transcription & AI Notes

## Recommended: Groq API

Use **Groq** for a simple first version of an automatic
recording-to-notes workflow. It provides speech-to-text and
chat-completion APIs through one API key.

-   Website / API key: https://console.groq.com/
-   Speech-to-text docs: https://console.groq.com/docs/speech-to-text
-   API reference: https://console.groq.com/docs/api-reference
-   Pricing and limits: https://groq.com/pricing/ and
    https://console.groq.com/docs/rate-limits

## Workflow

1.  An audio recording is already saved in your storage (for example,
    private S3 or Cloudflare R2).
2.  A background worker picks up recordings marked `pending`.
3.  The worker sends the audio to Groq's transcription endpoint.
4.  It sends the transcript to a Groq chat model with a prompt to create
    structured notes.
5.  Save the transcript, summary, and status in your database.

**Transcription model:** `whisper-large-v3-turbo`\
**Transcription endpoint:**
`POST https://api.groq.com/openai/v1/audio/transcriptions`

Groq supports an audio `url` parameter, so the worker can provide a
temporary signed URL for a private recording. Supported formats include
MP3, MP4, M4A, WAV, OGG, FLAC, and WEBM. The documented free-tier direct
attachment limit is 25 MB; use URL-based processing or split/compress
larger recordings as appropriate.

## Example: Transcribe an existing recording (Node.js)

``` ts
import Groq from "groq-sdk";

const groq = new Groq({ apiKey: process.env.GROQ_API_KEY });

const transcript = await groq.audio.transcriptions.create({
  url: signedAudioUrl, // temporary URL to the stored recording
  model: "whisper-large-v3-turbo",
  response_format: "verbose_json",
});

const text = transcript.text;
```

Then summarize the transcript:

``` ts
const result = await groq.chat.completions.create({
  model: "openai/gpt-oss-120b", // verify current free-plan model availability
  messages: [
    {
      role: "system",
      content: `Create accurate meeting notes from the transcript.
Return: short summary, key discussion points, decisions, action items,
owners (only if stated), and next steps. Do not invent details.`,
    },
    { role: "user", content: text },
  ],
});

const notes = result.choices[0]?.message?.content;
```

Install the SDK with `npm install groq-sdk`.

## Important implementation notes

-   Keep the API key on the backend; never expose it in browser code.
-   Keep recordings private and generate short-lived signed URLs.
-   Add job states such as `pending`, `processing`, `completed`, and
    `failed`.
-   Use retries with backoff for rate-limit (`429`) and temporary
    errors.
-   Large recordings may need chunking with a little overlap; merge the
    transcript carefully.
-   For long transcripts, summarize in chunks first, then create one
    final summary.
-   Ask users for permission before processing recordings, and define a
    retention/deletion policy.

## Free-tier note

Groq has a free plan, but it is **rate-limited, not unlimited**. Limits
and available models can change and may differ by account. Check the
current Limits page in your Groq Console before estimating capacity or
launching to users. If usage grows, compare the paid rates before
switching plans.

## Sources

-   Groq Speech-to-Text: https://console.groq.com/docs/speech-to-text
-   Groq API Reference: https://console.groq.com/docs/api-reference
-   Groq Rate Limits: https://console.groq.com/docs/rate-limits
-   Groq Pricing: https://groq.com/pricing/
