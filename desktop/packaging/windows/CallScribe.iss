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
