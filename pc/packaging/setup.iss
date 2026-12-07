; Windows installer for the PC Ultimate Controller server (built by .github/workflows/build.yml).
; It installs the app, makes it start with Windows with administrator rights (so clicks also reach
; admin windows), allows it through the firewall, and opens the page with the phone QR code.
#ifndef AppVersion
  #define AppVersion "1.0"
#endif
#define AppExe "PC Controller.exe"
#define TaskName "PC Ultimate Controller"

[Setup]
AppId={{6C1B7F0E-2B7A-4D35-9A4E-3F1D2C8B7A10}
AppName=PC Ultimate Controller
AppVersion={#AppVersion}
AppPublisher=Mohammad Alabedi
DefaultDirName={autopf}\PC Ultimate Controller
DisableProgramGroupPage=yes
DisableDirPage=yes
PrivilegesRequired=admin
OutputDir=..\..\out
OutputBaseFilename=PC-Controller-Setup
SetupIconFile=app.ico
UninstallDisplayIcon={app}\{#AppExe}
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern
CloseApplications=force

[Files]
Source: "..\dist\PC Controller\*"; DestDir: "{app}"; Flags: recursesubdirs ignoreversion

[Icons]
Name: "{autoprograms}\PC Ultimate Controller - connect a phone"; Filename: "{app}\{#AppExe}"; Parameters: "--phone-link"

[Run]
Filename: "{sys}\netsh.exe"; Parameters: "advfirewall firewall delete rule name=""{#TaskName}"""; Flags: runhidden
Filename: "{sys}\netsh.exe"; Parameters: "advfirewall firewall add rule name=""{#TaskName}"" dir=in action=allow program=""{app}\{#AppExe}"" enable=yes profile=any"; Flags: runhidden
Filename: "{sys}\schtasks.exe"; Parameters: "/Create /TN ""{#TaskName}"" /TR ""\""{app}\{#AppExe}\"""" /SC ONLOGON /RL HIGHEST /F"; Flags: runhidden
; the phone page first: it also creates the settings, so the server starts with the same identity
Filename: "{app}\{#AppExe}"; Parameters: "--phone-link"; Flags: runasoriginaluser waituntilterminated; StatusMsg: "Preparing the phone link..."
Filename: "{sys}\schtasks.exe"; Parameters: "/Run /TN ""{#TaskName}"""; Flags: runhidden

[UninstallRun]
Filename: "{sys}\schtasks.exe"; Parameters: "/End /TN ""{#TaskName}"""; Flags: runhidden; RunOnceId: "EndTask"
Filename: "{sys}\taskkill.exe"; Parameters: "/F /IM ""{#AppExe}"""; Flags: runhidden; RunOnceId: "Kill"
Filename: "{sys}\schtasks.exe"; Parameters: "/Delete /TN ""{#TaskName}"" /F"; Flags: runhidden; RunOnceId: "DeleteTask"
Filename: "{sys}\netsh.exe"; Parameters: "advfirewall firewall delete rule name=""{#TaskName}"""; Flags: runhidden; RunOnceId: "Firewall"

[Code]
function PrepareToInstall(var NeedsRestart: Boolean): String;
var
  Code: Integer;
begin
  // stop a running copy (installed or the older one run from source) so files can be replaced
  Exec(ExpandConstant('{sys}\schtasks.exe'), '/End /TN "{#TaskName}"', '', SW_HIDE, ewWaitUntilTerminated, Code);
  Exec(ExpandConstant('{sys}\taskkill.exe'), '/F /IM "{#AppExe}"', '', SW_HIDE, ewWaitUntilTerminated, Code);
  Result := '';
end;
