; Installer of Tunedrift for Windows (Inno Setup 6):  ISCC /DVersion=3.9.4.0 installer\tunedrift.iss
; Input: dist\Tunedrift (PyInstaller --onedir). Output: dist\Tunedrift-Setup.exe
;
; For this user only: no administrator needed. The user's data (%APPDATA%\MusicFlowPlay) is never touched, not even
; when Tunedrift is removed.
;
; Options of its own, besides Inno Setup's:
;   /REOPEN              opens Tunedrift at the end (server/updater.py, "Restart now")
;   /UPDATE              an update: the desktop icon is not made again if it was deleted
;   /OLDEXE="path"       replaces the single-file Tunedrift.exe of before 3.9.4 by a shortcut of the same name
;   --apply-update PATH [--reopen]   how Tunedrift 3.9.1 to 3.9.3 start a new version: see InitializeSetup
#ifndef Version
  #error Give the version: /DVersion=a.b.c.d
#endif

[Setup]
AppId={{6B0B3F0E-6C39-4E0B-9C55-7D1E8C1F39A4}
AppName=Tunedrift
AppVersion={#Version}
AppVerName=Tunedrift {#Version}
AppPublisher=Captain TV 1
AppPublisherURL=https://github.com/captentv1/tunedrift
VersionInfoVersion={#Version}
DefaultDirName={localappdata}\Programs\Tunedrift
DisableProgramGroupPage=yes
DisableDirPage=auto
PrivilegesRequired=lowest
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0
SetupMutex=TunedriftSetup
CloseApplications=yes
RestartApplications=no
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern
SetupIconFile=..\build\tunedrift.ico
UninstallDisplayIcon={app}\Tunedrift.exe
UninstallDisplayName=Tunedrift
OutputDir=..\dist
OutputBaseFilename=Tunedrift-Setup
ShowLanguageDialog=no

[Languages]
Name: "en"; MessagesFile: "compiler:Default.isl"
Name: "fr"; MessagesFile: "compiler:Languages\French.isl"

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"

[InstallDelete]
; The parts of the version before: files that the new one no longer has must not stay.
Type: filesandordirs; Name: "{app}\_internal"

[Files]
Source: "..\dist\Tunedrift\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\Tunedrift"; Filename: "{app}\Tunedrift.exe"
Name: "{autodesktop}\Tunedrift"; Filename: "{app}\Tunedrift.exe"; Tasks: desktopicon; Check: not HasParam('/UPDATE')

[Run]
Filename: "{app}\Tunedrift.exe"; Parameters: "--after-setup"; Description: "{cm:LaunchProgram,Tunedrift}"; Flags: postinstall nowait skipifsilent
Filename: "{app}\Tunedrift.exe"; Parameters: "--after-setup"; Flags: nowait; Check: ReopenSilently

[Code]
function HasParam(Name: String): Boolean;
var
  I: Integer;
begin
  Result := False;
  for I := 1 to ParamCount do
    if CompareText(ParamStr(I), Name) = 0 then
      Result := True;
end;

{ Tunedrift was opened while it was being updated (server/launch.py leaves this file and closes). }
function ReopenFlag: String;
begin
  Result := ExpandConstant('{userappdata}\MusicFlowPlay\reopen');
end;

function ReopenSilently: Boolean;
begin
  Result := WizardSilent and (HasParam('/REOPEN') or FileExists(ReopenFlag));
end;

{ Tunedrift 3.9.1 to 3.9.3 start the new version with "--apply-update <their file> [--reopen]": this installer starts
  itself again as a silent installation that takes over from that file. }
function InitializeSetup: Boolean;
var
  I, Code: Integer;
  Args: String;
begin
  Result := True;
  DeleteFile(ReopenFlag);
  for I := 1 to ParamCount - 1 do
    if ParamStr(I) = '--apply-update' then
    begin
      Args := '/SILENT /SUPPRESSMSGBOXES /NORESTART /OLDEXE="' + ParamStr(I + 1) + '"';
      if HasParam('--reopen') then
        Args := Args + ' /REOPEN';
      { After this one has ended: only one installer at a time (SetupMutex). }
      Exec(ExpandConstant('{cmd}'), '/C ping -n 3 127.0.0.1 >nul & start "" "' + ExpandConstant('{srcexe}') + '" ' + Args,
        '', SW_HIDE, ewNoWait, Code);
      Result := False;
      Exit;
    end;
end;

function PrepareToInstall(var NeedsRestart: Boolean): String;
var
  Code: Integer;
begin
  { Asks the windows of Tunedrift to close, as with their X. An old single-file Tunedrift must not stay open: the new
    one would show the old one's page. }
  Exec(ExpandConstant('{sys}\taskkill.exe'), '/FI "IMAGENAME eq Tunedrift.exe" /FI "WINDOWTITLE eq Tunedrift"', '',
    SW_HIDE, ewWaitUntilTerminated, Code);
  Sleep(2000);
  Result := '';
end;

procedure ReplaceOldExe(Old: String);
var
  I: Integer;
begin
  if (Old = '') or (CompareText(ExtractFileName(Old), 'Tunedrift-Setup.exe') = 0) or not FileExists(Old)
    or (CompareText(ExtractFileExt(Old), '.exe') <> 0) or (CompareText(Old, ExpandConstant('{app}\Tunedrift.exe')) = 0) then
    Exit;
  for I := 1 to 60 do
  begin
    if DeleteFile(Old) then
    begin
      CreateShellLink(ChangeFileExt(Old, '.lnk'), 'Tunedrift', ExpandConstant('{app}\Tunedrift.exe'), '',
        ExpandConstant('{app}'), '', 0, SW_SHOWNORMAL);
      Exit;
    end;
    Sleep(1000);  { it is still closing }
  end;
  Log('The old file could not be removed: ' + Old);
end;

procedure CurStepChanged(CurStep: TSetupStep);
begin
  if CurStep = ssPostInstall then
    ReplaceOldExe(ExpandConstant('{param:OLDEXE|}'));
  if CurStep = ssDone then
    DeleteFile(ReopenFlag);
end;
