"use strict";

// UI language is separate from Whisper's automatic speech-language detection.
// Keys are English source strings so missing entries remain readable.
const hindiStrings = {
  "Home": "होम", "Settings": "सेटिंग्स", "Search calls": "कॉल खोजें", "Calls": "कॉल",
  "Import audio": "ऑडियो इम्पोर्ट करें", "Saved on your computer": "आपके कंप्यूटर पर सेव है",
  "Start recording": "रिकॉर्डिंग शुरू करें", "Stop recording": "रिकॉर्डिंग रोकें", "Auto-detect": "अपने आप पहचानें",
  "Idle": "तैयार", "Transcribing": "ट्रांसक्रिप्ट बन रहा है", "Summarizing": "सारांश बन रहा है",
  "Ready for a call": "कॉल के लिए तैयार", "Back to calls": "कॉल पर वापस जाएँ",
  "Whisper model": "Whisper मॉडल", "Ollama model": "Ollama मॉडल", "Summary provider": "सारांश प्रोवाइडर",
  "Notes folder": "नोट्स का फ़ोल्डर", "Save settings": "सेटिंग्स सेव करें", "Pull model": "मॉडल डाउनलोड करें",
  "Transcript only": "सिर्फ़ ट्रांसक्रिप्ट", "UI language": "ऐप की भाषा", "Copy diagnostics": "डायग्नोस्टिक्स कॉपी करें",
  "Diagnostics copied": "डायग्नोस्टिक्स कॉपी हो गए", "Open setup wizard": "सेटअप विज़ार्ड खोलें",
  "Set up CallScribe": "CallScribe सेट अप करें", "Language": "भाषा", "Microphone": "माइक्रोफ़ोन",
  "System audio": "सिस्टम ऑडियो", "Speech model": "आवाज़ का मॉडल", "Local summaries": "लोकल सारांश",
  "Live mic level": "माइक का लाइव लेवल", "Summaries": "सारांश",
  "Transcript language": "ट्रांसक्रिप्ट की भाषा", "Cloud API base URL": "Cloud API का पता",
  "Cloud model": "क्लाउड मॉडल", "Cloud API key": "Cloud API की कुंजी", "Test connection": "कनेक्शन जाँचें",
  "Remove key": "कुंजी हटाएँ", "Test microphone (8 seconds)": "माइक जाँचें (8 सेकंड)",
  "Automatic (recommended)": "अपने आप चुनें (सुझाया विकल्प)",
  "Stored only in OS Keychain / Credential Manager": "सिर्फ़ OS Keychain / Credential Manager में सेव होगी",
  "Audio and transcripts stay on this computer by default. Cloud features are optional. You can return to this setup from Settings.": "ऑडियो और ट्रांसक्रिप्ट डिफ़ॉल्ट रूप से इसी कंप्यूटर पर रहते हैं। क्लाउड सुविधाएँ वैकल्पिक हैं। सेटिंग्स से यह सेटअप फिर खोल सकते हैं।",
  "Cloud summary: fast, needs internet and an API key; sends the transcript to the chosen server. Ollama: free and private on this computer.": "क्लाउड सारांश तेज़ है; इंटरनेट और API कुंजी चाहिए। ट्रांसक्रिप्ट आपके चुने सर्वर पर जाता है। Ollama मुफ़्त है और इसी कंप्यूटर पर निजी रहता है।",
  "Native app audio works with speakers, wired earphones and Bluetooth. No BlackHole setup is needed. Allow CallScribe in System Settings → Privacy & Security → Screen & System Audio Recording when asked. Screen Recording is needed only for the app-audio fallback; no screen images are saved.": "नेटिव ऐप ऑडियो स्पीकर, तार वाले ईयरफ़ोन और Bluetooth के साथ काम करता है। BlackHole सेटअप की ज़रूरत नहीं। पूछे जाने पर System Settings → Privacy & Security → Screen & System Audio Recording में CallScribe को अनुमति दें। Screen Recording सिर्फ़ ऑडियो के वैकल्पिक तरीके के लिए चाहिए; स्क्रीन की तस्वीरें सेव नहीं होतीं।",
  "Test recording": "टेस्ट रिकॉर्डिंग", "Step {n} of {total}": "चरण {n} / {total}",
  "Choose your language": "अपनी भाषा चुनें",
  "Audio and transcripts stay on this computer. You can return to this setup from Settings.": "ऑडियो और ट्रांसक्रिप्ट इसी कंप्यूटर पर रहते हैं। सेटिंग्स से यह सेटअप फिर खोल सकते हैं।",
  "Continue": "आगे बढ़ें", "Back": "पीछे", "Set up later": "बाद में सेट अप करें", "Close": "बंद करें", "Finish": "पूरा करें",
  "Allow microphone": "माइक्रोफ़ोन की अनुमति दें",
  "CallScribe uses your microphone for the You channel. Choose Allow in the system prompt. No call is saved during this permission check.": "CallScribe आपकी आवाज़ You चैनल पर रिकॉर्ड करता है। सिस्टम पूछे तो अनुमति दें। इस जाँच में कोई कॉल सेव नहीं होगी।",
  "If access is blocked, open system Settings → Privacy & Security → Microphone and allow CallScribe, then retry.": "अनुमति बंद हो तो सिस्टम सेटिंग्स → गोपनीयता और सुरक्षा → माइक्रोफ़ोन में CallScribe को अनुमति देकर फिर कोशिश करें।",
  "Install BlackHole 2ch": "BlackHole 2ch इंस्टॉल करें", "Check again": "फिर जाँचें",
  "Open Audio MIDI Setup from Applications → Utilities.": "Applications → Utilities से Audio MIDI Setup खोलें।",
  "Click + → Create Multi-Output Device.": "+ → Create Multi-Output Device पर क्लिक करें।",
  "Select your speakers/headphones and BlackHole 2ch. Enable Drift Correction for BlackHole; use the same sample rate on both devices.": "अपने स्पीकर/हेडफ़ोन और BlackHole 2ch चुनें। BlackHole के लिए Drift Correction चालू करें और दोनों की सैंपल रेट समान रखें।",
  "In System Settings → Sound → Output, select the Multi-Output Device. Keep your microphone as input.": "System Settings → Sound → Output में Multi-Output Device चुनें। इनपुट में अपना माइक्रोफ़ोन रखें।",
  "Them captures what you hear. The test plays a short, quiet tone and checks only the system audio channel.": "Them में कंप्यूटर पर सुनाई देने वाला ऑडियो आता है। टेस्ट एक छोटी, धीमी ध्वनि बजाकर सिर्फ़ सिस्टम ऑडियो चैनल जाँचता है।",
  "Windows uses WASAPI loopback. No extra driver or routing setup is needed. Select the speakers/headphones you use for calls, then test.": "Windows में WASAPI loopback इस्तेमाल होता है। अलग ड्राइवर या रूटिंग की ज़रूरत नहीं। कॉल वाले स्पीकर/हेडफ़ोन चुनकर टेस्ट करें।",
  "Choose a loopback input in your audio configuration, then test.": "ऑडियो कॉन्फ़िगरेशन में loopback इनपुट चुनकर टेस्ट करें।",
  "Test system audio": "सिस्टम ऑडियो टेस्ट करें", "Available": "उपलब्ध", "Missing": "उपलब्ध नहीं",
  "Download / Resume": "डाउनलोड / फिर शुरू करें",
  "RAM: {ram} GB · Recommended: {model}": "RAM: {ram} GB · सुझाया मॉडल: {model}",
  "Small uses less memory; large-v3-turbo is recommended at 16 GB or more. You can choose any model. Downloads need internet and free disk space. Retry resumes cached partial files after interruption.": "Small कम मेमोरी लेता है; 16 GB या ज़्यादा RAM पर large-v3-turbo सुझाया जाता है। आप मॉडल बदल सकते हैं। डाउनलोड के लिए इंटरनेट और खाली जगह चाहिए। रुकने पर दोबारा शुरू करने से आंशिक डाउनलोड का उपयोग होगा।",
  "Install Ollama": "Ollama इंस्टॉल करें",
  "Install the free Ollama app, open it, then choose a model and Pull model. Summaries run on this computer.": "मुफ़्त Ollama ऐप इंस्टॉल करके खोलें। मॉडल चुनकर डाउनलोड करें। सारांश इसी कंप्यूटर पर बनेगा।",
  "Skip, transcript only": "छोड़ें, सिर्फ़ ट्रांसक्रिप्ट",
  "You can add summaries later in Settings. Skipping never sends transcript text to a provider.": "सेटिंग्स से बाद में सारांश चालू कर सकते हैं। छोड़ने पर ट्रांसक्रिप्ट किसी प्रोवाइडर को नहीं भेजा जाएगा।",
  "Record for 10 seconds": "10 सेकंड रिकॉर्ड करें",
  "Speak a short sentence in Hindi or English. We record 10 seconds, show the transcript here and remove the temporary audio. This does not create a saved call.": "हिंदी या अंग्रेज़ी में कुछ बोलें। 10 सेकंड रिकॉर्ड करके यहीं ट्रांसक्रिप्ट दिखेगा और अस्थायी ऑडियो हट जाएगा। यह सेव की गई कॉल नहीं बनेगी।",
  "Recording… {n}s remaining": "रिकॉर्डिंग… {n} सेकंड बाकी", "Creating the test transcript…": "टेस्ट का ट्रांसक्रिप्ट बन रहा है…",
  "Working…": "काम चल रहा है…", "Ready": "तैयार", "Try again": "फिर कोशिश करें",
  "No speech detected. Check your microphone and try again.": "आवाज़ नहीं मिली। माइक्रोफ़ोन जाँचकर फिर कोशिश करें।",
  "Mic only: set up system audio to capture Them as well.": "सिर्फ़ माइक्रोफ़ोन: Them के लिए सिस्टम ऑडियो सेट अप करें।",
  "Setup can be resumed from Settings.": "सेटिंग्स से सेटअप फिर शुरू कर सकते हैं।",
  "Could not complete this step. Check permissions, your connection and free disk space, then try again.": "यह चरण पूरा नहीं हुआ। अनुमति, इंटरनेट और खाली जगह जाँचकर फिर कोशिश करें।",
  "Connection lost. Restart CallScribe to reconnect.": "कनेक्शन टूट गया। दोबारा जोड़ने के लिए CallScribe फिर खोलें।",
  "System audio was captured on Them.": "Them चैनल पर सिस्टम ऑडियो मिल गया।",
  "Microphone access is working.": "माइक्रोफ़ोन की अनुमति काम कर रही है।",
  "The test tone was not captured on Them. Check your system output and loopback setup, then test again.": "Them पर टेस्ट ध्वनि नहीं मिली। सिस्टम आउटपुट और loopback सेटअप जाँचकर फिर टेस्ट करें।",
  "Could not open the microphone. Allow microphone access in system Settings, check the selected input and try again.": "माइक्रोफ़ोन नहीं खुला। सिस्टम सेटिंग्स में अनुमति और चुना हुआ इनपुट जाँचकर फिर कोशिश करें।",
  "The speech model download was interrupted. Check your connection and free disk space, then choose Download / Resume.": "मॉडल डाउनलोड रुक गया। इंटरनेट और खाली जगह जाँचकर डाउनलोड / फिर शुरू करें चुनें।",
  "Access was denied. Allow the requested permission in system Settings, then try again.": "अनुमति नहीं मिली। सिस्टम सेटिंग्स में अनुमति देकर फिर कोशिश करें।",
  "Could not transcribe the test. Check microphone access and download the speech model, then try again.": "टेस्ट का ट्रांसक्रिप्ट नहीं बना। माइक्रोफ़ोन की अनुमति जाँचें और आवाज़ का मॉडल डाउनलोड करके फिर कोशिश करें।",
  "There is not enough free disk space. Free some space, then try again.": "डिस्क में जगह कम है। कुछ जगह खाली करके फिर कोशिश करें।",
  "Could not reach Ollama. Install and start Ollama, then try again.": "Ollama से कनेक्शन नहीं हुआ। उसे इंस्टॉल करके शुरू करें, फिर कोशिश करें।",
  "This action could not be completed. Try again, or copy diagnostics from Settings for help.": "यह काम पूरा नहीं हुआ। फिर कोशिश करें या मदद के लिए सेटिंग्स से डायग्नोस्टिक्स कॉपी करें।",
  "Skip to call details": "कॉल के विवरण पर जाएँ", "Title, summary or transcript": "शीर्षक, सारांश या ट्रांसक्रिप्ट",
  "A place for every conversation.": "हर बातचीत के नोट्स, एक जगह।",
  "Record a call or bring in audio. Return to the details whenever you need them.": "कॉल रिकॉर्ड करें या ऑडियो जोड़ें। जब चाहें विवरण फिर देखें।",
  "Apps to auto-record": "अपने आप रिकॉर्ड होने वाले ऐप", "Edit contact rules": "कॉलर के नियम बदलें",
  "Only selected apps can start automatic recording. Browser microphone activity is treated as Google Meet; manual recording is always available.": "सिर्फ़ चुने हुए ऐप अपने आप रिकॉर्डिंग शुरू कर सकते हैं। ब्राउज़र के माइक्रोफ़ोन उपयोग को Google Meet माना जाता है। खुद रिकॉर्डिंग कभी भी शुरू कर सकते हैं।",
  "Ready for your next call": "आपकी अगली कॉल के लिए तैयार",
  "Choose your calling app above, then start recording. Tell the other person before you begin.": "ऊपर कॉल ऐप चुनकर रिकॉर्डिंग शुरू करें। शुरू करने से पहले दूसरे व्यक्ति को बताएँ।",
  "You and Them stay on separate channels. Live meters show when each side is audible.": "You और Them की आवाज़ अलग चैनल पर रहती है। मीटर से दोनों तरफ़ की आवाज़ जाँचें।",
  "Already have a recording?": "रिकॉर्डिंग पहले से है?", "Drop audio anywhere in this window, or choose a file.": "इस विंडो में ऑडियो डालें या फ़ाइल चुनें।",
  "Choose audio file": "ऑडियो फ़ाइल चुनें", "Recording, summaries and your phone connection.": "रिकॉर्डिंग, सारांश और फ़ोन का कनेक्शन।",
  "Transcription & summaries": "ट्रांसक्रिप्ट और सारांश", "The model downloads on the first transcription.": "पहले ट्रांसक्रिप्ट के समय मॉडल डाउनलोड होगा।",
  "Ollama (local)": "Ollama (लोकल)", "Files": "फ़ाइलें", "Watched folders": "निगरानी वाले फ़ोल्डर",
  "New calls go here. Existing notes stay in their current folder. The config file keeps its current location.": "नई कॉल यहाँ सेव होंगी। पुराने नोट्स और कॉन्फ़िगरेशन अपनी जगह पर रहेंगे।",
  "One absolute folder path per line": "हर लाइन में एक फ़ोल्डर का पूरा पता", "The notes folder's inbox is always watched.": "नोट्स फ़ोल्डर के inbox पर हमेशा नज़र रखी जाती है।",
  "Delete audio after days": "इतने दिन बाद ऑडियो हटाएँ", "0 keeps audio forever. When enabled, expired audio is permanently removed; notes and transcripts are kept.": "0 पर ऑडियो हमेशा रहेगा। चालू करने पर पुराने ऑडियो स्थायी रूप से हटेंगे; नोट्स और ट्रांसक्रिप्ट रहेंगे।",
  "Recording & server": "रिकॉर्डिंग और सर्वर", "Auto-detect calls": "कॉल अपने आप पहचानें", "Server port": "सर्वर पोर्ट",
  "Phone upload token": "फ़ोन अपलोड टोकन", "Regenerate phone token": "नया फ़ोन टोकन बनाएँ",
  "A token is always required. Regenerating it disconnects the paired phone until you scan the new QR. Port changes take effect after restarting CallScribe.": "टोकन ज़रूरी है। नया टोकन बनाने पर फ़ोन फिर QR स्कैन करने के बाद जुड़ेगा। पोर्ट बदलने के बाद CallScribe फिर खोलें।",
  "Maximum upload size (MB)": "अधिकतम अपलोड साइज़ (MB)", "Uploads per minute per address": "हर पते से प्रति मिनट अपलोड",
  "Apps and contacts to record": "रिकॉर्ड होने वाले ऐप और कॉलर", "Contact mode": "कॉलर मोड", "Record everyone": "सबको रिकॉर्ड करें",
  "Everyone except a blocklist": "ब्लॉकलिस्ट को छोड़कर सभी", "Only an allowlist": "सिर्फ़ अनुमति वाली सूची", "Ask me each time": "हर बार मुझसे पूछें",
  "Allow unknown callers (still follows the selected mode)": "अनजान कॉलर की अनुमति दें (चुना हुआ मोड लागू रहेगा)",
  "Names or phone numbers": "नाम या फ़ोन नंबर", "One name or number per line": "हर लाइन में एक नाम या नंबर",
  "Default country code": "डिफ़ॉल्ट देश कोड", "Wait for your choice (seconds)": "आपके जवाब का इंतज़ार (सेकंड)",
  "After the timeout": "समय पूरा होने के बाद", "Skip": "छोड़ें", "Record": "रिकॉर्ड करें", "Save recording rules": "रिकॉर्डिंग के नियम सेव करें",
  "Connect your Android phone": "अपना Android फ़ोन जोड़ें", "Desktop address": "डेस्कटॉप का पता", "Token": "टोकन", "Certificate SHA-256": "सर्टिफ़िकेट SHA-256",
  "Use the same Wi-Fi on both devices.": "दोनों डिवाइस एक Wi-Fi पर रखें।", "Record this call?": "यह कॉल रिकॉर्ड करें?",
  "Tell the other person before recording.": "रिकॉर्डिंग से पहले दूसरे व्यक्ति को बताएँ।", "Cancel": "रद्द करें", "Delete": "हटाएँ",
  "Move this call to Trash?": "यह कॉल Trash में डालें?", "Move to Trash": "Trash में डालें",
  "The note and its audio will move to the .trash folder inside your notes folder.": "नोट और ऑडियो आपके नोट्स फ़ोल्डर के .trash में जाएँगे।",
  "Drop your recording": "अपनी रिकॉर्डिंग यहाँ डालें", "We'll save the transcript and create call notes.": "ट्रांसक्रिप्ट सेव होगा और कॉल के नोट्स बनेंगे।",
  "Re-summarise": "सारांश फिर बनाएँ", "Copy summary": "सारांश कॉपी करें", "Full transcript": "पूरा ट्रांसक्रिप्ट", "Summary pending": "सारांश बाकी है",
  "Processing": "प्रोसेस हो रहा है", "Needs attention": "जाँच ज़रूरी है", "Allow caller window titles": "कॉलर की विंडो पढ़ने की अनुमति दें"
};
let uiLanguage = "en";
// Capture only bundled UI text before app.js inserts any notes/transcripts.
// Never walk dynamic call content, which may itself contain a translated phrase.
const staticText = [];
const uiWalker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
while (uiWalker.nextNode()) {
  const node = uiWalker.currentNode;
  const source = node.textContent.trim();
  if (source in hindiStrings && !node.parentElement.closest("script, style, [data-i18n]") &&
      !(node.parentElement.tagName === "OPTION" && !node.parentElement.hasAttribute("value"))) staticText.push({ node, source });
}
const staticAttributes = [...document.querySelectorAll("[placeholder], [aria-label]")].flatMap((node) =>
  ["placeholder", "aria-label"].filter((attr) => node.getAttribute(attr) in hindiStrings).map((attr) => ({ node, attr, source: node.getAttribute(attr) })));
function t(source, values = {}) {
  let text = uiLanguage === "hi" ? (hindiStrings[source] || source) : source;
  for (const [key, value] of Object.entries(values)) text = text.replaceAll(`{${key}}`, String(value));
  return text;
}
function setLanguage(language) {
  uiLanguage = language === "hi" ? "hi" : "en";
  document.documentElement.lang = uiLanguage;
  document.querySelectorAll("[data-i18n]").forEach((node) => { node.textContent = t(node.dataset.i18n); });
  for (const { node, source } of staticText) if (node.isConnected) node.textContent = t(source);
  for (const { node, attr, source } of staticAttributes) if (node.isConnected) node.setAttribute(attr, t(source));
  const choice = document.getElementById("ui-language");
  if (choice) choice.value = uiLanguage;
}
