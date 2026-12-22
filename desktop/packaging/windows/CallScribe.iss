; CallScribe's unsigned, per-user Windows installer.
; The onedir source is kept beside this script at ../../dist/pyinstaller/Windows.

#ifndef AppVersion
  #define AppVersion "0.1.4"
#endif

[Setup]
AppId={{F6B1B3F1-8E6A-4B88-9FE4-9E4C4A6AF6D8}
AppName=CallScribe
AppVersion={#AppVersion}
AppPublisher=CallScribe
DefaultDirName={localappdata}\Programs\CallScribe
DefaultGroupName=CallScribe
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
OutputBaseFilename=CallScribe-Windows-Setup
Compression=lzma2
SolidCompression=yes
WizardStyle=modern
SetupIconFile=..\..\..\assets\CallScribe.ico
UninstallDisplayIcon={app}\CallScribe.exe
Uninstallable=yes
RestartApplications=no

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "Create a desktop shortcut"; GroupDescription: "Additional shortcuts:"; Flags: unchecked

[Files]
Source: "..\..\dist\pyinstaller\Windows\CallScribe\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\CallScribe"; Filename: "{app}\CallScribe.exe"; WorkingDir: "{app}"
Name: "{autodesktop}\CallScribe"; Filename: "{app}\CallScribe.exe"; WorkingDir: "{app}"; Tasks: desktopicon

[Run]
Filename: "{app}\CallScribe.exe"; Description: "Launch CallScribe"; WorkingDir: "{app}"; Flags: nowait postinstall skipifsilent
; An in-app update runs silently, so it reopens CallScribe itself.
Filename: "{app}\CallScribe.exe"; WorkingDir: "{app}"; Flags: nowait; Check: Relaunch

[Code]
function OpenProcess(Access: LongWord; Inherit: LongWord; ProcessId: LongWord): LongWord;
  external 'OpenProcess@kernel32.dll stdcall';
function WaitForSingleObject(Handle: LongWord; Milliseconds: LongWord): LongWord;
  external 'WaitForSingleObject@kernel32.dll stdcall';
function CloseHandle(Handle: LongWord): LongWord;
  external 'CloseHandle@kernel32.dll stdcall';

function Relaunch: Boolean;
begin
  Result := ExpandConstant('{param:RELAUNCH|0}') = '1';
end;

{ The app being updated is still quitting: its files are locked until it has gone. }
function InitializeSetup: Boolean;
var
  ProcessId: Integer;
  Handle: LongWord;
begin
  ProcessId := StrToIntDef(ExpandConstant('{param:UPDATEPID|0}'), 0);
  if ProcessId > 0 then
  begin
    Handle := OpenProcess($00100000, 0, ProcessId);
    if Handle <> 0 then
    begin
      WaitForSingleObject(Handle, 60000);
      CloseHandle(Handle);
    end;
  end;
  Result := True;
end;
