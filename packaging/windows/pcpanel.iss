; Inno Setup script for the PCPanel Quarkus native image.
;
; The installer asks whether to install for the current user (recommended: no administrator
; rights, under %LOCALAPPDATA%\Programs\PCPanel) or for all users (one elevation prompt, under
; Program Files). An upgrade keeps the kind of install it finds. Only an install under Program
; Files can start PCPanel as administrator at logon: a scheduled task with highest privileges
; must never start a file that a program without administrator rights can replace.
;
; The GraalVM native image is NOT a single self-contained file: native-image emits
; the executable plus a set of companion DLLs (jSerialComm.dll, jaas.dll, jvm.dll,
; ...) that the binary loads from its own directory at runtime via
; java.library.path. The whole `dist` folder therefore has to be installed together.
;
; Build:
;   iscc /DMyAppVersion=1.8.123 /DSourceDir=..\..\target\windows-dist packaging\windows\pcpanel.iss
;
; Defines (override on the iscc command line):
;   MyAppVersion  - display/version-info version (default 1.8.0)
;   SourceDir     - folder containing PCPanel.exe + companion DLLs (default ..\..\target\windows-dist)
;   OutputDir     - where the installer is written       (default ..\..\target)

#ifndef MyAppVersion
  #define MyAppVersion "1.8.0"
#endif
#ifndef SourceDir
  #define SourceDir "..\..\target\windows-dist"
#endif
#ifndef OutputDir
  #define OutputDir "..\..\target"
#endif

#define MyAppName "PCPanel"
#define MyAppPublisher "PCPanel"
#define MyAppURL "https://github.com/nvdweem/PCPanel"
#define MyAppExeName "PCPanel.exe"

[Setup]
; A fixed AppId keeps upgrades in place (replaces the old jpackage upgrade UUID).
AppId={{9421bff0-3840-414c-8563-407fbcd1d04d}
AppName={#MyAppName}
AppVersion={#MyAppVersion}
AppVerName={#MyAppName} {#MyAppVersion}
AppPublisher={#MyAppPublisher}
AppPublisherURL={#MyAppURL}
AppSupportURL={#MyAppURL}/issues
AppUpdatesURL={#MyAppURL}/releases
VersionInfoVersion={#MyAppVersion}
DefaultDirName={autopf}\{#MyAppName}
DefaultGroupName={#MyAppName}
DisableProgramGroupPage=yes
; Per-user by default; `dialog` offers the all-users install (and /ALLUSERS, /CURRENTUSER). On an
; upgrade UsePreviousPrivileges (default yes) picks the mode of the existing install without asking,
; which the silent self-update relies on.
PrivilegesRequired=lowest
PrivilegesRequiredOverridesAllowed=dialog
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
SetupIconFile=..\icons\app-icon.ico
UninstallDisplayIcon={app}\{#MyAppExeName}
WizardStyle=modern
Compression=lzma2/max
SolidCompression=yes
OutputDir={#OutputDir}
OutputBaseFilename=PCPanel-{#MyAppVersion}-setup
; A running PCPanel locks its own exe + companion DLLs, so it must be closed before we overwrite them.
; We close it ourselves in PrepareToInstall (graceful WM_CLOSE, then a forced kill) — see [Code] below.
; `force` is the backstop: if anything is still holding a file when the Restart Manager runs, it is
; terminated silently instead of showing the user a "please close these applications" page (which they
; could not act on for a headless tray app anyway).
CloseApplications=force
RestartApplications=no

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"

[Tasks]
; checkablealone: a parent task is otherwise only selectable through its children, which would tie this
; box to the administrator sub-option below.
Name: "startup"; Description: "Start {#MyAppName} automatically when I sign in to Windows"; GroupDescription: "Startup:"; Flags: checkablealone
; Sub-option: start elevated. A plain HKCU\Run entry always launches unelevated, so administrator
; startup is set up as a scheduled task with highest privileges. Listed only where the files that task
; starts are out of reach of unelevated programs (AdminStartupAllowed). A task that isn't listed counts as
; not selected, whatever /TASKS or the remembered selection says.
; dontinheritcheck: ticking the parent leaves this one alone, so the two toggle independently.
Name: "startup\admin"; Description: "Run it as administrator (needed to control apps that run elevated)"; GroupDescription: "Startup:"; Flags: unchecked dontinheritcheck; Check: AdminStartupAllowed
Name: "desktopicon"; Description: "Create a desktop shortcut"; GroupDescription: "Additional shortcuts:"; Flags: unchecked

[InstallDelete]
; Libraries of the Java2D drawing that earlier versions shipped; an upgrade would otherwise leave them behind.
Type: files; Name: "{app}\awt.dll"
Type: files; Name: "{app}\xawt.dll"
Type: files; Name: "{app}\fontmanager.dll"
Type: files; Name: "{app}\freetype.dll"
Type: files; Name: "{app}\javajpeg.dll"
Type: files; Name: "{app}\lcms.dll"
Type: files; Name: "{app}\mlib_image.dll"

[Files]
; Recursively copy the entire native-image distribution (exe + companion DLLs).
Source: "{#SourceDir}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{group}\{#MyAppName}"; Filename: "{app}\{#MyAppExeName}"
Name: "{group}\Uninstall {#MyAppName}"; Filename: "{uninstallexe}"
Name: "{autodesktop}\{#MyAppName}"; Filename: "{app}\{#MyAppExeName}"; Tasks: desktopicon
; What the [Run] entries below hand to Explorer, which takes a file but no arguments for it.
Name: "{app}\start-installed"; Filename: "{app}\{#MyAppExeName}"; Parameters: "/postinstall"
Name: "{app}\start-updated"; Filename: "{app}\{#MyAppExeName}"; Parameters: "/updated"

[Registry]
; Normal (unelevated) autostart for the current user. The "quiet" argument marks the launch as one the
; OS performed at logon rather than one the user performed, so a duplicate launch does not open the UI
; (see Main.isAutostartLaunch). Skipped when the administrator-startup sub-option is chosen (a scheduled
; task is used instead) so the app does not start twice.
Root: HKCU; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueType: string; \
    ValueName: "{#MyAppName}"; ValueData: """{app}\{#MyAppExeName}"" quiet"; \
    Flags: uninsdeletevalue; Check: WantsRunKeyAutostart
; Drop the Run value again when this install does not want it — autostart switched off, or moved to the
; administrator scheduled task. Inno only ever writes the entry above, so without this a re-install that
; changes the choice leaves the old registration in place and the app is launched twice at logon.
Root: HKCU; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueType: none; \
    ValueName: "{#MyAppName}"; Flags: deletevalue; Check: not WantsRunKeyAutostart

[Run]
; The app is started by Explorer, through a shortcut. Setup runs with Windows' RedirectionGuard, and a
; process it starts inherits that for good: PCPanel, and every program it starts, could then not follow
; folder links made without administrator rights, such as the "current" folders of Scoop.
;
; Offer to launch the app right after installation finishes. The /postinstall argument tells the app
; this launch came straight from the installer, so it opens the UI in the browser and shows the
; post-install/update dialog (changelog + how the UI opens). It does NOT set up
; OS auto-start — this is a one-shot launch.
Filename: "{win}\explorer.exe"; Parameters: """{app}\start-installed.lnk"""; Description: "Launch {#MyAppName} now"; \
    Flags: nowait postinstall skipifsilent
; Auto-update relaunch. The in-app updater runs this installer silently with `/UPDATE=1`, which skips the
; interactive "Launch now" entry above (skipifsilent). This entry re-launches the freshly updated app in
; that case so an unattended update ends with it running again. It passes `/updated`, which flags the
; "just updated" dialog for the UI but does NOT open a browser: the update was triggered from the
; already-open UI, whose websocket reconnects and shows the dialog itself — a second tab to the same UI
; would be redundant. WantsUpdateRelaunch gates this to the /UPDATE=1 run. runasoriginaluser: an
; all-users update runs elevated, and the app must come back with the rights it had before.
Filename: "{win}\explorer.exe"; Parameters: """{app}\start-updated.lnk"""; \
    Flags: nowait runasoriginaluser; Check: WantsUpdateRelaunch and not StartedElevated
; Explorer would start the app without administrator rights, so an app that had them is started directly.
Filename: "{app}\{#MyAppExeName}"; Parameters: "/updated"; \
    Flags: nowait runasoriginaluser; Check: WantsUpdateRelaunch and StartedElevated

[UninstallDelete]
; Installers the in-app updater downloads when it runs as administrator (WindowsInstallerUpdater).
Type: filesandordirs; Name: "{app}\updates"

[UninstallRun]
; Make sure a running instance is stopped before files are removed.
Filename: "{cmd}"; Parameters: "/C taskkill /IM ""{#MyAppExeName}"" /F"; \
    Flags: runhidden; RunOnceId: "KillPCPanel"

[Code]
const
  StartupTaskName = 'PCPanel';
  RunKey = 'Software\Microsoft\Windows\CurrentVersion\Run';
  // Inno's uninstall key for this install; its presence is what makes a run an upgrade. Keep the GUID
  // in sync with [Setup] AppId.
  UninstallKey = 'Software\Microsoft\Windows\CurrentVersion\Uninstall\{9421bff0-3840-414c-8563-407fbcd1d04d}_is1';
  // Win32 class name registered by TrayServiceWin for the app's (invisible) message window, and the
  // WM_CLOSE message we post to it. Keep the class name in sync with TrayServiceWin.WINDOW_CLASS.
  TrayWindowClass = 'PCPanelTrayWindow';
  WM_CLOSE = $0010;
  TASK_RUNLEVEL_HIGHEST = 1; // of the Task Scheduler's COM interface

var
  // The scheduled task exists and stays, although this install did not ask for it (see SettleAdminTask).
  AdminTaskLeft: Boolean;

// True for a path under Program Files, where only administrators can write.
function IsUnderProgramFiles(const Path: String): Boolean;
begin
  Result := (Path <> '') and
    (Pos(Lowercase(AddBackslash(ExpandConstant('{commonpf}'))), Lowercase(ExpandFileName(Path))) = 1);
end;

// Whether this install may start PCPanel as administrator at logon. Checked against the chosen folder
// too: an all-users install can be put anywhere, and a folder outside Program Files is often writable by
// every user.
function AdminStartupAllowed: Boolean;
begin
  Result := IsAdminInstallMode and IsUnderProgramFiles(AddBackslash(WizardDirValue));
end;

function WantsAdminStartup: Boolean;
begin
  Result := AdminStartupAllowed and WizardIsTaskSelected('startup\admin');
end;

// True when this install wants the plain HKCU\Run autostart: the user asked for autostart and did not
// pick the elevated variant, which uses a scheduled task instead. The two must never both be
// registered — the app would be launched twice at every logon.
function WantsRunKeyAutostart: Boolean;
begin
  Result := WizardIsTaskSelected('startup') and not WantsAdminStartup and not AdminTaskLeft;
end;

// Handle to the running instance's tray window, or 0 if PCPanel is not running.
function FindTrayWindow: HWND;
begin
  Result := FindWindowByClassName(TrayWindowClass);
end;

// Close any running PCPanel before its files are overwritten. A running instance locks its own exe and
// the companion DLLs it loaded, so an in-place upgrade fails unless it is stopped first. We ask it to
// shut down gracefully (WM_CLOSE, handled by TrayServiceWin -> normal Quarkus shutdown, which saves
// settings and releases the file locks), wait for it to go, and force-kill only as a fallback.
procedure CloseRunningInstance;
var
  wnd: HWND;
  resultCode: Integer;
  i: Integer;
begin
  wnd := FindTrayWindow;
  if wnd <> 0 then
  begin
    Log('PCPanel is running; asking it to close gracefully (WM_CLOSE).');
    PostMessage(wnd, WM_CLOSE, 0, 0);
    // Wait up to ~8s for it to shut down and release its locks.
    for i := 1 to 40 do
    begin
      if FindTrayWindow = 0 then
        Break;
      Sleep(200);
    end;
    if FindTrayWindow = 0 then
    begin
      // Give the shutdown hooks (settings save, tray cleanup) a moment to finish after the window is gone.
      Sleep(500);
      Log('PCPanel closed gracefully.');
      Exit;
    end;
    Log('PCPanel did not close in time; forcing termination.');
  end;

  // Fallback: force-terminate any lingering PCPanel.exe (graceful close timed out, or a process is
  // running without a tray window). Harmless no-op when nothing is running.
  Exec(ExpandConstant('{cmd}'), '/C taskkill /IM "{#MyAppExeName}" /F', '',
    SW_HIDE, ewWaitUntilTerminated, resultCode);
  Sleep(1000); // let the OS release the file handles before we start copying
end;

// True when the in-app auto-updater launched this installer (it passes /UPDATE=1). Used to relaunch the
// app after a silent update, since the normal "Launch now" [Run] entry is skipped in silent mode.
function WantsUpdateRelaunch: Boolean;
begin
  Result := ExpandConstant('{param:UPDATE|0}') = '1';
end;

// True when Setup had administrator rights from the start, as when a PCPanel that runs as administrator
// updates itself. An all-users Setup that asked for them itself was started again by an unelevated
// Setup, which passes /SPAWNWND.
function StartedElevated: Boolean;
begin
  Result := IsAdmin and (ExpandConstant('{param:SPAWNWND|}') = '');
end;

// True if our scheduled task exists. Querying does not need elevation, so we can check before
// prompting for UAC.
function StartupTaskExists: Boolean;
var
  ResultCode: Integer;
begin
  Result := Exec(ExpandConstant('{sys}\schtasks.exe'), '/Query /TN "' + StartupTaskName + '"', '', SW_HIDE,
    ewWaitUntilTerminated, ResultCode) and (ResultCode = 0);
end;

// What the scheduled task of our name starts, whether with highest privileges, and whether whenever anyone
// signs in. False when it can't be read. Through the Task Scheduler's COM interface, because schtasks.exe
// answers in the language of Windows and in the console's code page, which loses some user names.
function ReadStartupTask(var Target: String; var Highest, AtEveryLogon: Boolean): Boolean;
var
  Service, Folder, Task, Definition, Principal, Actions, Action: Variant;
  Xml: String;
  Start: Integer;
begin
  Target := '';
  Highest := False;
  AtEveryLogon := False;
  Result := False;
  try
    Service := CreateOleObject('Schedule.Service');
    Service.Connect();
    Folder := Service.GetFolder('\');
    Task := Folder.GetTask(StartupTaskName);
    Definition := Task.Definition;
    Principal := Definition.Principal;
    Highest := Principal.RunLevel = TASK_RUNLEVEL_HIGHEST;
    // From its XML, as a trigger's kind is the property Type, a word this language doesn't take as a name.
    Xml := Definition.XmlText;
    Start := Pos('<LogonTrigger>', Xml);
    if Start > 0 then
    begin
      Xml := Copy(Xml, Start, Pos('</LogonTrigger>', Xml) - Start);
      AtEveryLogon := Pos('<UserId>', Xml) = 0;
    end;
    Actions := Definition.Actions;
    Action := Actions.Item(1);
    Target := Action.Path;
    Target := RemoveQuotes(Trim(Target));
    Result := True;
  except
    Log('The startup task could not be read: ' + GetExceptionMessage);
  end;
end;

// The executable the scheduled task starts, or '' when that can't be read.
function StartupTaskTarget: String;
var
  Highest, AtEveryLogon: Boolean;
begin
  if not ReadStartupTask(Result, Highest, AtEveryLogon) then
    Result := '';
end;

// The scheduled task starts something as administrator; an unreadable one counts too. Every program can make
// a task of our name without administrator rights, but not one with highest privileges. Such a task is not
// ours: it is left alone, and says nothing about how PCPanel starts.
function ElevatedStartupTaskExists: Boolean;
var
  Target: String;
  Highest, AtEveryLogon: Boolean;
begin
  Result := StartupTaskExists and (not ReadStartupTask(Target, Highest, AtEveryLogon) or Highest);
end;

// The scheduled task starts a file outside Program Files as administrator, so any program of this user can
// have its own code started that way by replacing that file. An unreadable target counts too.
function UnsafeStartupTaskExists: Boolean;
begin
  Result := ElevatedStartupTaskExists and not IsUnderProgramFiles(StartupTaskTarget);
end;

procedure RemoveAdminStartupTask; forward;

// Create an "on logon" scheduled task that runs the app with highest privileges. Only an all-users
// install gets here, which already runs elevated. The /tr value is quoted and the inner quotes escaped
// (\") the way schtasks expects, so the space in "Program Files" works.
procedure CreateAdminStartupTask;
var
  ResultCode: Integer;
  Params: string;
begin
  // A task that is there already can be another program's, which would keep its rights to change it.
  if StartupTaskExists then
    RemoveAdminStartupTask;
  Params := '/Create /TN "' + StartupTaskName + '" /TR "\"' + ExpandConstant('{app}\{#MyAppExeName}') +
            '\" quiet" /SC ONLOGON /RL HIGHEST /F';
  if (not Exec(ExpandConstant('{sys}\schtasks.exe'), Params, '', SW_HIDE, ewWaitUntilTerminated, ResultCode)) or (ResultCode <> 0) then
    SuppressibleMsgBox('PCPanel was installed, but the administrator startup task could not be created.' + #13#10 +
                       'Run the installer again to retry.', mbInformation, MB_OK, IDOK);
end;

// Deleting the task needs elevation: directly when we have it, else through one UAC confirmation. An
// instance the task started runs elevated, where an unelevated installer can't close it, so the
// confirmed command ends that too.
procedure RemoveAdminStartupTask;
var
  ResultCode: Integer;
  DeleteParams: String;
begin
  DeleteParams := '/Delete /TN "' + StartupTaskName + '" /F';
  if IsAdmin then
    Exec(ExpandConstant('{sys}\schtasks.exe'), DeleteParams, '', SW_HIDE, ewWaitUntilTerminated, ResultCode)
  else
    ShellExec('runas', ExpandConstant('{cmd}'),
      '/S /C ""' + ExpandConstant('{sys}\taskkill.exe') + '" /IM "{#MyAppExeName}" /F & "' +
      ExpandConstant('{sys}\schtasks.exe') + '" ' + DeleteParams + '"',
      '', SW_HIDE, ewWaitUntilTerminated, ResultCode);
end;

// Removes a scheduled task this install does not want. An all-users install owns the task. A per-user
// install only removes one that starts a file any program can replace, and leaves the task of an
// all-users install next to it alone. A silent update without elevation can't ask for it: the task then
// stays, and PCPanel itself reports it (WindowsAutostart) in the update dialog and the settings.
procedure SettleAdminTask;
begin
  AdminTaskLeft := False;
  if not ElevatedStartupTaskExists then
    Exit;
  if UnsafeStartupTaskExists or (IsAdminInstallMode and not WantsAdminStartup) then
  begin
    if IsAdmin or not WizardSilent then
      RemoveAdminStartupTask;
    if UnsafeStartupTaskExists then
    begin
      Log('The startup task still starts a file outside Program Files as administrator.');
      SuppressibleMsgBox('PCPanel still starts as administrator from a folder that any program can change.' + #13#10 +
                         'You can correct this in PCPanel, under Settings, General.', mbError, MB_OK, IDOK);
    end;
  end;
  AdminTaskLeft := ElevatedStartupTaskExists;
end;

// This all-users install would end up next to a per-user one, with two apps and two uninstall entries.
function PerUserInstallInTheWay: Boolean;
begin
  Result := IsAdminInstallMode and RegKeyExists(HKCU, UninstallKey);
end;

// Uninstalling the per-user install (the settings in the user's profile stay): its uninstaller is a file
// any program of the user can replace, so it runs with the user's own rights, never with ours. That only
// works when Setup was started without elevation, which is what /REPLACEUSERINSTALL=1 from
// InitializeSetup stands for.
function ReplacesPerUserInstall: Boolean;
begin
  Result := ExpandConstant('{param:REPLACEUSERINSTALL|0}') = '1';
end;

procedure RemovePerUserInstall;
var
  Uninstaller: String;
  ResultCode: Integer;
begin
  if not RegQueryStringValue(HKCU, UninstallKey, 'UninstallString', Uninstaller) then
    Exit;
  try
    if not ExecAsOriginalUser(RemoveQuotes(Uninstaller), '/VERYSILENT /SUPPRESSMSGBOXES /NORESTART', '', SW_HIDE,
      ewWaitUntilTerminated, ResultCode) then
      Log('The per-user uninstaller could not be started: ' + SysErrorMessage(ResultCode));
  except
    Log('The per-user uninstaller could not be started: ' + GetExceptionMessage);
  end;
end;

// Starts this installer again for all users. Through cmd.exe, because Windows refuses Setup access to its
// own file (error 5); `start` returns at once and reports whether the program could be started.
function RestartForAllUsers: Boolean;
var
  ResultCode: Integer;
begin
  Result := Exec(ExpandConstant('{cmd}'), '/S /C "start "" "' + ExpandConstant('{srcexe}') +
    '" /ALLUSERS /REPLACEUSERINSTALL=1"', '', SW_HIDE, ewWaitUntilTerminated, ResultCode) and (ResultCode = 0);
end;

function CurrentUserGivenOnCommandLine: Boolean;
var
  i: Integer;
begin
  Result := False;
  for i := 1 to ParamCount do
    if CompareText(ParamStr(i), '/CURRENTUSER') = 0 then
      Result := True;
end;

// An update that would install for this user only, next to an install for all users. Inno settles on that
// when it finds both in the registry and can't ask, and any program can write the key of a per-user
// install, with a folder of its choice for PCPanel to be put in and started from. A per-user PCPanel that
// updates itself says so with /CURRENTUSER.
function UpdateLeavesAllUsersInstall: Boolean;
begin
  Result := WantsUpdateRelaunch and not IsAdminInstallMode and RegKeyExists(HKLM, UninstallKey) and
    not CurrentUserGivenOnCommandLine;
end;

// A per-user install whose scheduled task starts it as administrator can't stay that way. Its owner
// chooses: move to an all-users install, which keeps the administrator startup, or start normally (the
// task is removed in SettleAdminTask). Setup's install mode is fixed by now, so moving means starting it
// again with /ALLUSERS. Not asked when Setup itself runs elevated, see RemovePerUserInstall.
function InitializeSetup: Boolean;
begin
  Result := not UpdateLeavesAllUsersInstall;
  if not Result then
    Log('Not updating: PCPanel is installed for all users, and this update would install it for one.');
  if not Result or IsAdminInstallMode or IsAdmin or WizardSilent or not UnsafeStartupTaskExists then
    Exit;
  case TaskDialogMsgBox('PCPanel starts as administrator',
      'That needs an installation for all users, in Program Files, where other programs can''t change PCPanel''s files.',
      mbInformation, MB_YESNOCANCEL, ['Install for &all users'#13#10'PCPanel keeps starting as administrator. Your settings stay.',
       'Install for &me only'#13#10'PCPanel starts without administrator rights. Windows asks you to confirm this change.'],
      IDYES) of
    IDYES:
      begin
        Result := False;
        if not RestartForAllUsers then
          MsgBox('The installer could not be started again. Uninstall PCPanel in Windows Settings, under Apps (your PCPanel ' +
                 'settings stay), then run this installer again and choose to install for all users.', mbError, MB_OK);
      end;
    IDCANCEL:
      Result := False;
  end;
end;

// Runs after the wizard, just before any file is copied.
function PrepareToInstall(var NeedsRestart: Boolean): String;
begin
  Result := '';
  if not PerUserInstallInTheWay or ReplacesPerUserInstall then
  begin
    CloseRunningInstance;
    // Before the per-user uninstaller, which would otherwise ask for elevation to delete the task.
    SettleAdminTask;
    if PerUserInstallInTheWay then
      RemovePerUserInstall;
  end;
  if PerUserInstallInTheWay then
    Result := 'PCPanel is already installed for your account only. Uninstall it first in Windows Settings, under Apps ' +
              '(your PCPanel settings stay), then run this installer again.';
end;

procedure CurStepChanged(CurStep: TSetupStep);
begin
  if CurStep = ssPostInstall then
    if WantsAdminStartup then
      CreateAdminStartupTask;
end;

function RunKeyAutostartExists: Boolean;
begin
  Result := RegValueExists(HKCU, RunKey, '{#MyAppName}');
end;

// An all-users install that replaces a per-user one counts as an upgrade of it.
function IsUpgrade: Boolean;
begin
  Result := RegKeyExists(HKA, UninstallKey) or PerUserInstallInTheWay;
end;

function TasksGivenOnCommandLine: Boolean;
begin
  Result := (ExpandConstant('{param:TASKS|}') <> '') or (ExpandConstant('{param:MERGETASKS|}') <> '');
end;

// The scheduled task is the one CreateAdminStartupTask makes: for this install, or for the per-user one it
// replaces. Only then has someone with administrator rights chosen to start PCPanel that way.
function AdminStartupRegistered: Boolean;
var
  Target, PerUserFolder: String;
  Highest, AtEveryLogon: Boolean;
begin
  Result := False;
  if not StartupTaskExists or not ReadStartupTask(Target, Highest, AtEveryLogon) then
    Exit;
  if Highest and AtEveryLogon then
  begin
    Result := CompareText(Target, AddBackslash(WizardDirValue) + '{#MyAppExeName}') = 0;
    if not Result and ReplacesPerUserInstall and RegQueryStringValue(HKCU, UninstallKey, 'InstallLocation', PerUserFolder) then
      Result := CompareText(Target, AddBackslash(PerUserFolder) + '{#MyAppExeName}') = 0;
  end;
  if not Result then
    Log('The scheduled task ' + StartupTaskName + ' is not the administrator startup of this install: ' + Target);
end;

// On an upgrade the startup options start out as what is actually registered on this machine: the
// elevated scheduled task, the HKCU\Run value, or neither. Inno's own starting point is the task
// selection it remembered from the previous install, which can disagree with the registration (an
// interactive install only records what its wizard showed; the entry the user relies on may predate
// it or have been chosen through a different install). A silent auto-update never shows the task page,
// so the preselection is what gets applied — starting from the machine state keeps autostart exactly
// as the user has it, and also re-records that state as the remembered selection for the next
// install. An explicit /TASKS or /MERGETASKS on the command line still wins.
// Where the administrator option isn't listed, selecting it does nothing: a scheduled task then leaves
// just "startup" selected, and the HKCU\Run value takes over once SettleAdminTask removed the task.
procedure SeedStartupTasksFromMachine;
begin
  if AdminStartupRegistered then
    WizardSelectTasks('startup,startup\admin')
  else if RunKeyAutostartExists then
    WizardSelectTasks('startup,!startup\admin')
  else
    WizardSelectTasks('!startup,!startup\admin');
end;

var
  StartupTasksSeeded: Boolean;

// Inno fills the task list (from its remembered selection) when the tasks page is entered, so the seed
// has to happen there, not in InitializeWizard. Silent runs enter the page too. Once only: a user who
// changes the boxes, goes Back and comes Forward again keeps their own selection.
procedure CurPageChanged(CurPageID: Integer);
begin
  if (CurPageID = wpSelectTasks) and not StartupTasksSeeded then
  begin
    StartupTasksSeeded := True;
    if IsUpgrade and not TasksGivenOnCommandLine then
      SeedStartupTasksFromMachine;
  end;
end;

// The task of another install (all-users next to per-user) is not ours to remove.
function StartupTaskIsOurs: Boolean;
var
  Target: String;
begin
  Result := StartupTaskExists;
  if Result then
  begin
    Target := StartupTaskTarget;
    Result := (Target = '') or (Pos(Lowercase(ExpandConstant('{app}\')), Lowercase(ExpandFileName(Target))) = 1);
  end;
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
begin
  // Only prompt for elevation if the task is actually present.
  if (CurUninstallStep = usUninstall) and StartupTaskIsOurs then
    RemoveAdminStartupTask;
end;
