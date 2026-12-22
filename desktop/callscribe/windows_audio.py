"""WASAPI process-tree loopback and communications-input capture via OS APIs.

No native library is loaded at import time. Every COM interface is created,
used and released on the capture thread. Unsupported process activation raises
an error so the caller can use ordinary endpoint loopback.
"""

from __future__ import annotations

from array import array
import ctypes as ct
import sys
import threading
import uuid

HRESULT = ct.c_int32
DWORD = ct.c_uint32
CALLBACK = getattr(ct, "WINFUNCTYPE", ct.CFUNCTYPE)


class GUID(ct.Structure):
    _fields_ = [("data", ct.c_ubyte * 16)]

    def __init__(self, value: str):
        super().__init__((ct.c_ubyte * 16).from_buffer_copy(uuid.UUID(value).bytes_le))


class WaveFormat(ct.Structure):
    _pack_ = 1
    _fields_ = [("tag", ct.c_uint16), ("channels", ct.c_uint16), ("rate", DWORD),
                ("bytes_per_second", DWORD), ("align", ct.c_uint16),
                ("bits", ct.c_uint16), ("extra", ct.c_uint16)]


class ActivationParams(ct.Structure):
    _fields_ = [("activation_type", DWORD), ("pid", DWORD), ("mode", DWORD)]


class Blob(ct.Structure):
    _fields_ = [("size", DWORD), ("data", ct.c_void_p)]


class VariantValue(ct.Union):
    _fields_ = [("blob", Blob), ("alignment", ct.c_uint64)]


class PropVariant(ct.Structure):
    _fields_ = [("vt", ct.c_uint16), ("reserved", ct.c_uint16 * 3), ("value", VariantValue)]


def _method(pointer, index: int, result, *types):
    table = ct.cast(pointer, ct.POINTER(ct.POINTER(ct.c_void_p))).contents
    return CALLBACK(result, ct.c_void_p, *types)(table[index])


def _check(code: int) -> None:
    if code < 0:
        raise OSError(f"WASAPI operation failed (0x{code & 0xffffffff:08x})")


def _release(pointer) -> None:
    if pointer:
        _method(pointer, 2, DWORD)(pointer)


def _query(pointer, iid: str):
    output = ct.c_void_p()
    _check(_method(pointer, 0, HRESULT, ct.POINTER(GUID), ct.POINTER(ct.c_void_p))(
        pointer, ct.byref(GUID(iid)), ct.byref(output)))
    return output


# Retain a timed-out activation handler until Windows invokes its callback.
# Releasing it early would leave the asynchronous OS operation with a dangling
# Python function pointer. Normal activations stay owned by the stream.
_pending_activations: list = []


class _Activation:
    def __init__(self):
        self.done = threading.Event()
        self.client = ct.c_void_p()
        self.result = 0
        self.refs = 1
        query_type = CALLBACK(HRESULT, ct.c_void_p, ct.POINTER(GUID), ct.POINTER(ct.c_void_p))
        ref_type = CALLBACK(DWORD, ct.c_void_p)
        complete_type = CALLBACK(HRESULT, ct.c_void_p, ct.c_void_p)

        def query(_self, iid, output):
            supported = ("00000000-0000-0000-c000-000000000046", "41d949ab-9862-444a-80f6-c261334da5eb",
                         "94ea2b94-e9cc-49e0-c0ff-ee64ca8f5b90")
            if bytes(iid.contents.data) not in {uuid.UUID(value).bytes_le for value in supported}:
                output[0] = None
                return -2147467262  # E_NOINTERFACE
            output[0] = ct.addressof(self.object)
            self.refs += 1
            return 0

        def add_ref(_self):
            self.refs += 1
            return self.refs

        def release(_self):
            self.refs -= 1
            return self.refs

        def complete(_self, operation):
            unknown = ct.c_void_p()
            activation_result = HRESULT()
            try:
                result = _method(operation, 3, HRESULT, ct.POINTER(HRESULT), ct.POINTER(ct.c_void_p))(
                    operation, ct.byref(activation_result), ct.byref(unknown))
                self.result = result if result < 0 else activation_result.value
                if self.result >= 0:
                    self.client = _query(unknown, "1cb9ad4c-dbfa-4c32-b178-c2f568a703b2")
            except Exception:
                self.result = -2147467259
            finally:
                _release(unknown)
                self.done.set()
            return 0

        self.callbacks = (query_type(query), ref_type(add_ref), ref_type(release), complete_type(complete))
        self.table = (ct.c_void_p * 4)(*(ct.cast(fn, ct.c_void_p).value for fn in self.callbacks))
        self.object = ct.pointer(self.table)


class WasapiStream:
    """16 kHz stereo PCM, downmixed to mono on read; supports process trees."""

    def __init__(self, *, pid: int | None = None, microphone: bool = False):
        if sys.platform != "win32":
            raise OSError("WASAPI is available on Windows only")
        self.pid, self.microphone = pid, microphone
        self.client = ct.c_void_p()
        self.capture = ct.c_void_p()
        self.endpoint_id = ""
        self._com = ct.OleDLL("ole32")
        self._com.CoInitializeEx.argtypes = [ct.c_void_p, DWORD]
        _check(self._com.CoInitializeEx(None, 0))  # MTA for async activation
        try:
            if pid:
                self.client = self._activate_process(pid)
            else:
                device, self.endpoint_id = self._default_device()
                try:
                    _check(_method(device, 3, HRESULT, ct.POINTER(GUID), DWORD, ct.c_void_p, ct.POINTER(ct.c_void_p))(
                        device, ct.byref(GUID("1cb9ad4c-dbfa-4c32-b178-c2f568a703b2")), 23, None, ct.byref(self.client)))
                finally:
                    _release(device)
            self.channels = 1 if microphone else 2
            fmt = WaveFormat(1, self.channels, 16000, 16000 * self.channels * 2, self.channels * 2, 16, 0)
            flags = 0x80000000 | 0x08000000 | (0 if microphone else 0x00020000)
            _check(_method(self.client, 3, HRESULT, ct.c_int, DWORD, ct.c_int64, ct.c_int64, ct.POINTER(WaveFormat), ct.c_void_p)(
                self.client, 0, flags, 0 if pid else 1_000_000, 0, ct.byref(fmt), None))
            _check(_method(self.client, 14, HRESULT, ct.POINTER(GUID), ct.POINTER(ct.c_void_p))(
                self.client, ct.byref(GUID("c8adbd64-e71e-48a0-a4de-185c395cd317")), ct.byref(self.capture)))
            _check(_method(self.client, 10, HRESULT)(self.client))
        except Exception:
            self.close()
            raise

    def _default_device(self):
        enumerator = ct.c_void_p()
        self._com.CoCreateInstance.argtypes = [ct.POINTER(GUID), ct.c_void_p, DWORD, ct.POINTER(GUID), ct.POINTER(ct.c_void_p)]
        _check(self._com.CoCreateInstance(ct.byref(GUID("bcde0395-e52f-467c-8e3d-c4579291692e")), None, 23,
                                         ct.byref(GUID("a95664d2-9614-4f35-a746-de8db63617e6")), ct.byref(enumerator)))
        device = ct.c_void_p()
        try:
            # eCapture/eCommunications for mic; eRender/eConsole for loopback.
            _check(_method(enumerator, 4, HRESULT, ct.c_int, ct.c_int, ct.POINTER(ct.c_void_p))(
                enumerator, 1 if self.microphone else 0, 2 if self.microphone else 0, ct.byref(device)))
            identifier = ct.c_void_p()
            _check(_method(device, 5, HRESULT, ct.POINTER(ct.c_void_p))(device, ct.byref(identifier)))
            try:
                endpoint = ct.wstring_at(identifier)
            finally:
                self._com.CoTaskMemFree.argtypes = [ct.c_void_p]
                self._com.CoTaskMemFree(identifier)
            return device, endpoint
        except Exception:
            _release(device)
            raise
        finally:
            _release(enumerator)

    def device_changed(self) -> bool:
        if self.pid:
            return False  # Process loopback follows all render endpoints itself.
        device, identifier = self._default_device()
        _release(device)
        return identifier != self.endpoint_id

    def _activate_process(self, pid: int):
        params = ActivationParams(1, pid, 0)  # PROCESS_LOOPBACK, INCLUDE_TARGET_PROCESS_TREE
        variant = PropVariant()
        variant.vt = 65  # VT_BLOB
        variant.value.blob = Blob(ct.sizeof(params), ct.addressof(params))
        handler = _Activation()
        # The OS can Release the completion handler just after invoking it.
        # Keep its ctypes vtable alive for the lifetime of this stream.
        self._activation_handler = handler
        operation = ct.c_void_p()
        activate = ct.WinDLL("Mmdevapi").ActivateAudioInterfaceAsync
        activate.argtypes = [ct.c_wchar_p, ct.POINTER(GUID), ct.POINTER(PropVariant), ct.c_void_p, ct.POINTER(ct.c_void_p)]
        activate.restype = HRESULT
        _check(activate("VAD\\Process_Loopback", ct.byref(GUID("1cb9ad4c-dbfa-4c32-b178-c2f568a703b2")),
                        ct.byref(variant), ct.byref(handler.object), ct.byref(operation)))
        try:
            if not handler.done.wait(5):
                _pending_activations.append(handler)
                raise TimeoutError("WASAPI process activation timed out")
            _check(handler.result)
            return handler.client
        finally:
            _release(operation)

    def read(self) -> bytes:
        frames = DWORD()
        _check(_method(self.capture, 5, HRESULT, ct.POINTER(DWORD))(self.capture, ct.byref(frames)))
        if not frames.value:
            return b""
        data, flags = ct.c_void_p(), DWORD()
        _check(_method(self.capture, 3, HRESULT, ct.POINTER(ct.c_void_p), ct.POINTER(DWORD), ct.POINTER(DWORD), ct.c_void_p, ct.c_void_p)(
            self.capture, ct.byref(data), ct.byref(frames), ct.byref(flags), None, None))
        try:
            pcm = b"\0" * (frames.value * self.channels * 2) if flags.value & 2 else ct.string_at(data, frames.value * self.channels * 2)
            if self.channels == 1:
                return pcm
            samples = array("h", pcm)
            return array("h", ((samples[index] + samples[index + 1]) // 2 for index in range(0, len(samples), 2))).tobytes()
        finally:
            _check(_method(self.capture, 4, HRESULT, DWORD)(self.capture, frames.value))

    def close(self):
        if self.client:
            _method(self.client, 11, HRESULT)(self.client)
        _release(self.capture); _release(self.client)
        self.capture = ct.c_void_p(); self.client = ct.c_void_p()
        self._com.CoUninitialize()


def call_process_id(app_name: str) -> int | None:
    """Find the app root so Chromium/Electron audio children are included."""
    if sys.platform != "win32":
        return None
    from ctypes import wintypes as wt
    from .app_catalog import APPS

    app = next((app for app in APPS if app_name.casefold() in {app.id, app.label.casefold(), *[name.casefold() for name in app.mac]}), None)
    if not app:
        return None

    class Entry(ct.Structure):
        _fields_ = [("size", DWORD), ("usage", DWORD), ("pid", DWORD), ("heap", ct.c_size_t),
                    ("module", DWORD), ("threads", DWORD), ("parent", DWORD), ("priority", ct.c_int32),
                    ("flags", DWORD), ("exe", ct.c_wchar * 260)]

    kernel = ct.WinDLL("kernel32", use_last_error=True)
    kernel.CreateToolhelp32Snapshot.argtypes = [DWORD, DWORD]
    kernel.CreateToolhelp32Snapshot.restype = wt.HANDLE
    kernel.Process32FirstW.argtypes = [wt.HANDLE, ct.POINTER(Entry)]
    kernel.Process32NextW.argtypes = [wt.HANDLE, ct.POINTER(Entry)]
    kernel.CloseHandle.argtypes = [wt.HANDLE]
    snapshot = kernel.CreateToolhelp32Snapshot(2, 0)
    if snapshot == ct.c_void_p(-1).value:
        return None
    candidates = []
    try:
        entry = Entry(); entry.size = ct.sizeof(entry)
        more = kernel.Process32FirstW(snapshot, ct.byref(entry))
        while more:
            if entry.exe.casefold() in {name.casefold() for name in app.windows}:
                candidates.append((entry.pid, entry.parent, entry.exe.casefold()))
            more = kernel.Process32NextW(snapshot, ct.byref(entry))
    finally:
        kernel.CloseHandle(snapshot)
    return _call_root(candidates)


def _call_root(candidates: list[tuple[int, int, str]]) -> int | None:
    pids = {pid for pid, _, _ in candidates}
    roots = [(pid, exe) for pid, parent, exe in candidates if parent not in pids]
    # With Chrome and Edge both open, guessing could record the wrong browser's
    # silence. None makes the caller record the speaker output instead.
    return roots[0][0] if len({exe for _, exe in roots}) == 1 else None
