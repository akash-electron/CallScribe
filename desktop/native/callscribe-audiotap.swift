import AppKit
import AVFoundation
import CoreAudio
import CoreMedia
import Foundation
import ScreenCaptureKit

// stdout is exclusively 16 kHz mono s16le; stderr is a small lifecycle protocol.
// No audio, app titles or device labels are logged or saved by this helper.
func argumentValue(_ name: String, defaultValue: String) -> String {
    guard let index = CommandLine.arguments.firstIndex(of: name), index + 1 < CommandLine.arguments.count else { return defaultValue }
    return CommandLine.arguments[index + 1]
}

final class PCMWriter {
    private let queue = DispatchQueue(label: "callscribe-pcm")
    private let slots = DispatchSemaphore(value: 128)
    private var previous: [Float] = []
    private var position = 0.0
    private var lastRate = 0.0

    func append(_ list: UnsafePointer<AudioBufferList>, format: AudioStreamBasicDescription) {
        guard format.mFormatID == kAudioFormatLinearPCM, format.mSampleRate > 0 else { return }
        let buffers = UnsafeMutableAudioBufferListPointer(UnsafeMutablePointer(mutating: list))
        let planar = format.mFormatFlags & kAudioFormatFlagIsNonInterleaved != 0
        let channels = max(1, Int(format.mChannelsPerFrame))
        let bytes = Int(format.mBitsPerChannel / 8)
        guard bytes > 0, let first = buffers.first else { return }
        let frames = Int(first.mDataByteSize) / (bytes * (planar ? 1 : channels))
        var mono = [Float](repeating: 0, count: frames)
        for channel in 0..<channels {
            guard channel < (planar ? buffers.count : channels) else { continue }
            let buffer = buffers[planar ? channel : 0]
            guard let data = buffer.mData else { continue }
            for frame in 0..<frames {
                let index = planar ? frame : frame * channels + channel
                guard (index + 1) * bytes <= Int(buffer.mDataByteSize) else { break }
                let value: Float
                if format.mFormatFlags & kAudioFormatFlagIsFloat != 0 && bytes == 4 {
                    value = data.loadUnaligned(fromByteOffset: index * bytes, as: Float.self)
                } else if format.mFormatFlags & kAudioFormatFlagIsFloat != 0 && bytes == 8 {
                    value = Float(data.loadUnaligned(fromByteOffset: index * bytes, as: Double.self))
                } else if bytes == 2 {
                    value = Float(data.loadUnaligned(fromByteOffset: index * bytes, as: Int16.self)) / 32768
                } else { return }
                mono[frame] += (value.isFinite ? value : 0) / Float(channels)
            }
        }
        guard slots.wait(timeout: .now()) == .success else { return }
        queue.async { [self, mono] in
            defer { slots.signal() }
            if lastRate != format.mSampleRate { previous = []; position = 0; lastRate = format.mSampleRate }
            let input = previous + mono
            var output = Data()
            while position + 1 < Double(input.count) {
                let left = Int(position)
                let fraction = Float(position - Double(left))
                let value = input[left] * (1 - fraction) + input[left + 1] * fraction
                var sample = Int16(max(-1, min(1, value)) * 32767).littleEndian
                withUnsafeBytes(of: &sample) { output.append(contentsOf: $0) }
                position += format.mSampleRate / 16_000
            }
            let consumed = min(input.count, Int(position))
            previous = Array(input.dropFirst(consumed))
            position -= Double(consumed)
            if !output.isEmpty { FileHandle.standardOutput.write(output) }
        }
    }

    func close() { queue.sync {} }
}

func appAliases(_ name: String) -> [String] {
    switch name.lowercased() {
    case "whatsapp", "whatsapp desktop": return ["WhatsApp"]
    case "meet", "google meet": return ["Google Chrome", "Microsoft Edge", "Safari", "Arc", "Firefox"]
    case "zoom": return ["zoom.us", "Zoom", "CptHost"]
    case "teams", "microsoft teams": return ["Microsoft Teams", "Microsoft Teams (work or school)", "MSTeams"]
    case "facetime": return ["FaceTime"]
    case "slack": return ["Slack"]
    case "telegram": return ["Telegram", "Telegram Desktop"]
    case "discord": return ["Discord", "Discord PTB", "Discord Canary"]
    default: return [name]
    }
}

func selectedApplication() -> NSRunningApplication? {
    if argumentValue("--app", defaultValue: "") == "CallScribe setup" {
        return NSRunningApplication(processIdentifier: getppid())
    }
    let pid = Int32(argumentValue("--pid", defaultValue: "0")) ?? 0
    if pid > 0 { return NSRunningApplication(processIdentifier: pid) }
    let aliases = appAliases(argumentValue("--app", defaultValue: "Call"))
    let matches = NSWorkspace.shared.runningApplications.filter { app in
        // WhatsApp's name starts with an invisible left-to-right mark.
        let name = String(String.UnicodeScalarView((app.localizedName ?? "").unicodeScalars.filter { $0.properties.generalCategory != .format }))
        return aliases.contains { $0.caseInsensitiveCompare(name) == .orderedSame }
    }
    if matches.count > 1, #available(macOS 14.4, *) {
        // Several browsers can be open; the one using the microphone is in the call.
        let recording = audioProcesses().filter { audioProperty($0, kAudioProcessPropertyIsRunningInput) == 1 }.map(audioProcessID)
        if let caller = matches.first(where: { app in recording.contains { belongs($0, to: app) } }) { return caller }
    }
    return matches.first(where: { $0.isActive }) ?? matches.first
}

func audioProcesses() -> [AudioObjectID] {
    var address = AudioObjectPropertyAddress(mSelector: kAudioHardwarePropertyProcessObjectList, mScope: kAudioObjectPropertyScopeGlobal, mElement: kAudioObjectPropertyElementMain)
    var size: UInt32 = 0
    guard AudioObjectGetPropertyDataSize(1, &address, 0, nil, &size) == noErr else { return [] }
    var processes = [AudioObjectID](repeating: 0, count: Int(size) / MemoryLayout<AudioObjectID>.size)
    let status = processes.withUnsafeMutableBytes { AudioObjectGetPropertyData(1, &address, 0, nil, &size, $0.baseAddress!) }
    return status == noErr ? processes : []
}

func audioProperty(_ object: AudioObjectID, _ selector: AudioObjectPropertySelector) -> UInt32? {
    var value: UInt32 = 0
    var size = UInt32(MemoryLayout<UInt32>.size)
    var address = AudioObjectPropertyAddress(mSelector: selector, mScope: kAudioObjectPropertyScopeGlobal, mElement: kAudioObjectPropertyElementMain)
    return AudioObjectGetPropertyData(object, &address, 0, nil, &size, &value) == noErr ? value : nil
}

func audioProcessID(_ object: AudioObjectID) -> pid_t {
    pid_t(bitPattern: audioProperty(object, kAudioProcessPropertyPID) ?? 0)
}

/// The app itself, a helper inside its bundle, or a system helper working for it (Safari's WebKit processes).
func belongs(_ pid: pid_t, to app: NSRunningApplication) -> Bool {
    if pid <= 0 { return false }
    if pid == app.processIdentifier { return true }
    var path = [CChar](repeating: 0, count: 4096)
    let root = app.bundleURL?.path ?? ""
    if proc_pidpath(pid, &path, UInt32(path.count)) > 0, !root.isEmpty, String(cString: path).hasPrefix(root + "/") { return true }
    typealias Responsible = @convention(c) (pid_t) -> pid_t
    guard let symbol = dlsym(UnsafeMutableRawPointer(bitPattern: -2), "responsibility_get_pid_responsible_for_pid") else { return false }
    return unsafeBitCast(symbol, to: Responsible.self)(pid) == app.processIdentifier
}

@available(macOS 14.4, *)
final class ProcessTapCapture {
    private let writer: PCMWriter
    private var tapID = AudioObjectID(kAudioObjectUnknown)
    private var aggregateID = AudioObjectID(kAudioObjectUnknown)
    private var ioProc: AudioDeviceIOProcID?

    init(writer: PCMWriter) { self.writer = writer }

    func start() throws {
        guard let app = selectedApplication() else { throw NSError(domain: "CallScribeAudio", code: 10) }
        // Include the app's audio subprocesses too (Chromium, Teams, Zoom).
        let ids = audioProcesses().filter { object in
            let pid = audioProcessID(object)
            // A source-install setup test runs as Python.app. Matching that
            // bundle path would include unrelated Python apps. The generated
            // setup tone belongs only to the requesting parent process.
            if argumentValue("--app", defaultValue: "") == "CallScribe setup" { return pid == app.processIdentifier }
            return belongs(pid, to: app)
        }
        guard !ids.isEmpty else { throw NSError(domain: "CallScribeAudio", code: 12) }
        let description = CATapDescription(monoMixdownOfProcesses: ids)
        description.name = "CallScribe audio tap"
        description.isPrivate = true
        description.muteBehavior = .unmuted
        try checked(AudioHardwareCreateProcessTap(description, &tapID))
        var format = AudioStreamBasicDescription()
        var size = UInt32(MemoryLayout<AudioStreamBasicDescription>.size)
        var address = AudioObjectPropertyAddress(mSelector: kAudioTapPropertyFormat, mScope: kAudioObjectPropertyScopeGlobal, mElement: kAudioObjectPropertyElementMain)
        try checked(AudioObjectGetPropertyData(tapID, &address, 0, nil, &size, &format))
        let aggregate: [String: Any] = [
            kAudioAggregateDeviceUIDKey: "com.callscribe.audiotap.\(UUID().uuidString)",
            kAudioAggregateDeviceNameKey: "CallScribe audio tap",
            kAudioAggregateDeviceIsPrivateKey: true,
            kAudioAggregateDeviceTapListKey: [[kAudioSubTapUIDKey: description.uuid.uuidString, kAudioSubTapDriftCompensationKey: true]],
            kAudioAggregateDeviceTapAutoStartKey: true
        ]
        try checked(AudioHardwareCreateAggregateDevice(aggregate as CFDictionary, &aggregateID))
        try checked(AudioDeviceCreateIOProcIDWithBlock(&ioProc, aggregateID, nil) { [weak self] _, input, _, _, _ in
            self?.writer.append(input, format: format)
        })
        try checked(AudioDeviceStart(aggregateID, ioProc))
    }

    private func checked(_ status: OSStatus) throws {
        if status != noErr { throw NSError(domain: "CallScribeAudio", code: Int(status)) }
    }

    func stop() {
        if let ioProc { _ = AudioDeviceStop(aggregateID, ioProc); _ = AudioDeviceDestroyIOProcID(aggregateID, ioProc) }
        if aggregateID != kAudioObjectUnknown { _ = AudioHardwareDestroyAggregateDevice(aggregateID) }
        if tapID != kAudioObjectUnknown { _ = AudioHardwareDestroyProcessTap(tapID) }
        ioProc = nil; aggregateID = kAudioObjectUnknown; tapID = kAudioObjectUnknown
    }
}

@available(macOS 13.0, *)
final class ScreenCaptureAudio: NSObject, SCStreamOutput, SCStreamDelegate {
    private let writer: PCMWriter
    private var stream: SCStream?
    private let ready = DispatchSemaphore(value: 0)
    private var startError: Error?
    private var microphone = false

    init(writer: PCMWriter) { self.writer = writer }

    // Called off the main queue: SCKit completes on the running main dispatch loop.
    func start(microphone: Bool) throws {
        self.microphone = microphone
        SCShareableContent.getExcludingDesktopWindows(true, onScreenWindowsOnly: false) { [self] content, error in
            if let error { startError = error; ready.signal(); return }
            guard let content, let display = content.displays.first else { startError = NSError(domain: "CallScribeAudio", code: 20); ready.signal(); return }
            let filter: SCContentFilter
            if microphone {
                filter = SCContentFilter(display: display, excludingApplications: content.applications, exceptingWindows: [])
            } else {
                let targetPID = selectedApplication()?.processIdentifier ?? getpid()
                guard let app = content.applications.first(where: { $0.processID == targetPID }) else { startError = NSError(domain: "CallScribeAudio", code: 21); ready.signal(); return }
                filter = SCContentFilter(display: display, including: [app], exceptingWindows: [])
            }
            let configuration = SCStreamConfiguration()
            configuration.capturesAudio = !microphone
            configuration.sampleRate = 48_000
            configuration.channelCount = 1
            configuration.excludesCurrentProcessAudio = !microphone
            // No screen output is registered or retained.
            configuration.width = 2; configuration.height = 2
            configuration.minimumFrameInterval = CMTime(value: 1, timescale: 1)
            let outputType: SCStreamOutputType
            if microphone {
                if #available(macOS 15.0, *) {
                    configuration.captureMicrophone = true
                    let device = argumentValue("--device", defaultValue: "")
                    if !device.isEmpty {
                        let discovery = AVCaptureDevice.DiscoverySession(deviceTypes: [.microphone, .external], mediaType: .audio, position: .unspecified)
                        configuration.microphoneCaptureDeviceID = discovery.devices.first(where: { $0.localizedName == device })?.uniqueID
                    }
                    outputType = .microphone
                } else { startError = NSError(domain: "CallScribeAudio", code: 22); ready.signal(); return }
            } else { outputType = .audio }
            let capture = SCStream(filter: filter, configuration: configuration, delegate: self)
            stream = capture
            do {
                try capture.addStreamOutput(self, type: outputType, sampleHandlerQueue: DispatchQueue(label: "callscribe-sckit"))
                capture.startCapture { error in self.startError = error; self.ready.signal() }
            } catch { startError = error; ready.signal() }
        }
        guard ready.wait(timeout: .now() + 15) == .success else { throw NSError(domain: "CallScribeAudio", code: 23) }
        if let startError { throw startError }
    }

    func stream(_ stream: SCStream, didOutputSampleBuffer sample: CMSampleBuffer, of type: SCStreamOutputType) {
        guard CMSampleBufferDataIsReady(sample),
              let description = CMSampleBufferGetFormatDescription(sample),
              let format = CMAudioFormatDescriptionGetStreamBasicDescription(description) else { return }
        var needed = 0
        _ = CMSampleBufferGetAudioBufferListWithRetainedBlockBuffer(sample, bufferListSizeNeededOut: &needed, bufferListOut: nil, bufferListSize: 0, blockBufferAllocator: nil, blockBufferMemoryAllocator: nil, flags: 0, blockBufferOut: nil)
        guard needed > 0 else { return }
        let raw = UnsafeMutableRawPointer.allocate(byteCount: needed, alignment: MemoryLayout<AudioBufferList>.alignment)
        defer { raw.deallocate() }
        let list = raw.bindMemory(to: AudioBufferList.self, capacity: 1)
        var retained: CMBlockBuffer?
        guard CMSampleBufferGetAudioBufferListWithRetainedBlockBuffer(sample, bufferListSizeNeededOut: nil, bufferListOut: list, bufferListSize: needed, blockBufferAllocator: nil, blockBufferMemoryAllocator: nil, flags: 0, blockBufferOut: &retained) == noErr else { return }
        writer.append(UnsafePointer(list), format: format.pointee)
    }

    func stream(_ stream: SCStream, didStopWithError error: Error) { fputs("ERROR stream-stopped\n", stderr); exit(3) }
    func stop() { stream?.stopCapture(completionHandler: nil); stream = nil }
}

struct AudioTapMain {
    static func main() {
        if CommandLine.arguments.contains("--check") {
            print("CallScribe audio helper OK")
            return
        }
        if CommandLine.arguments.contains("--find-app") {
            // Diagnostics only: resolve the call app without opening any audio.
            print(selectedApplication()?.bundleIdentifier ?? "not found")
            return
        }
        signal(SIGPIPE, SIG_IGN)
        signal(SIGTERM, SIG_IGN); signal(SIGINT, SIG_IGN)
        let lifecycle = DispatchQueue(label: "callscribe-capture-lifecycle")
        let writer = PCMWriter()
        var activeStop: (() -> Void)?
        let stop = { lifecycle.async { activeStop?(); writer.close(); exit(0) } }
        let term = DispatchSource.makeSignalSource(signal: SIGTERM, queue: .global())
        let interrupt = DispatchSource.makeSignalSource(signal: SIGINT, queue: .global())
        term.setEventHandler(handler: stop); interrupt.setEventHandler(handler: stop)
        term.resume(); interrupt.resume()
        DispatchQueue.global().async {
            while !FileHandle.standardInput.readData(ofLength: 1).isEmpty {}
            stop()
        }
        lifecycle.async {
            do {
                let mode = argumentValue("--mode", defaultValue: "process-tap")
                if mode == "process-tap", #available(macOS 14.4, *) {
                    let capture = ProcessTapCapture(writer: writer)
                    activeStop = capture.stop
                    try capture.start()
                } else if mode != "process-tap", #available(macOS 13.0, *) {
                    let capture = ScreenCaptureAudio(writer: writer)
                    activeStop = capture.stop
                    try capture.start(microphone: mode == "microphone")
                } else { throw NSError(domain: "CallScribeAudio", code: 1) }
                fputs("READY\n", stderr); fflush(stderr)
            } catch {
                activeStop?(); writer.close()
                fputs("ERROR capture-unavailable\n", stderr)
                exit(2)
            }
        }
        dispatchMain()
    }
}

// Keep plain `swiftc -O callscribe-audiotap.swift` working, without library flags.
AudioTapMain.main()
