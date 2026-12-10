"""Public error messages never echo exception payloads or local paths."""

import errno


def friendly_error(error: Exception, operation: str = "operation") -> str:
    if isinstance(error, PermissionError):
        return "Access was denied. Allow the requested permission in system Settings, then try again."
    if isinstance(error, OSError) and error.errno == errno.ENOSPC:
        return "There is not enough free disk space. Free some space, then try again."
    messages = {
        "recording": "Could not open the microphone. Allow microphone access in system Settings, check the selected input and try again.",
        "system": "The test tone was not captured on Them. Check your system output and loopback setup, then test again.",
        "whisper": "The speech model download was interrupted. Check your connection and free disk space, then choose Download / Resume.",
        "test": "Could not transcribe the test. Check microphone access and download the speech model, then try again.",
        "processing": "Could not process this audio. Check the audio file, model download and free disk space, then try again.",
    }
    return messages.get(operation, "This action could not be completed. Try again, or copy diagnostics from Settings for help.")
