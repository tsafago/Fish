# Fish for administrators

What you need to install, update, configure and support Fish on managed Windows PCs.
The commands here are for Fish 0.11.0 beta; replace the version in file names as releases change.

## What goes where

| | For one account (default) | For all users |
| --- | --- | --- |
| Programs | `%LOCALAPPDATA%\Fish` | `%ProgramFiles%\Fish` |
| Start menu | the account's own | all users |
| Needs administrator rights | no | yes, to install, update and remove |
| Installers kept for repairs | `%LOCALAPPDATA%\Fish Setup Sources` | `%ProgramFiles%\Fish Setup Sources` |
| Setup log | `%TEMP%\Fish-setup.log` | `%SystemRoot%\Logs\Fish\Fish-setup.log` |

Removing Fish as an administrator, or as SYSTEM, also logs to `%SystemRoot%\Logs\Fish` when an all-users installation is involved.

Whatever the scope, each person's own data is kept in their profile and is never part of an installation:

| | Location |
| --- | --- |
| Profiles, shortcuts and settings | `%APPDATA%\Fish\workspace.xml` |
| Fish's log | `%APPDATA%\Fish\logs\fish-0.log` (newest) to `fish-4.log` |
| Saved passwords | Windows Credential Manager, for that account only |
| Kiosk mode switch | `HKLM\SOFTWARE\Fish\KioskMode` (`REG_DWORD`), for the whole computer |

Setup never deletes a folder that holds a `workspace.xml`, and uninstalling leaves all of the above in place.

## Choose one scope per PC

**For one account** is what setup does when a person runs it: no administrator rights, and that person can update Fish from inside Fish.

**For all users** is what a software distribution tool gets. Setup started by the SYSTEM account installs for all users without being told to, because that account has no desktop of its own; an administrator gets the same with `/allusers`. Updating then needs administrator rights too. A standard user who chooses **Check for updates** will be asked for an administrator, so plan to push each release yourself.

Keep to one of the two on any PC. They do not interfere with each other and share each person's settings, but both leave a Start menu entry. To move a PC from one account to all users, run `/uninstall /quiet` as that account first.

## Unattended setup

```
Fish-0.11.0-setup.exe /quiet                  install or update; one account, or all users when run as SYSTEM
Fish-0.11.0-setup.exe /quiet /allusers        install or update for all users (administrator)
Fish-0.11.0-setup.exe /uninstall /quiet       remove Fish; settings are kept
Fish-0.11.0-setup.exe /plan /quiet            report what setup would do; change nothing
```

Setup is a windowed program, so a command prompt does not wait for it by itself. Use `start /wait` in a batch file or `Start-Process -Wait -PassThru` in PowerShell when you need the exit code. Distribution tools wait on their own.

| Switch | Meaning |
| --- | --- |
| `/quiet` | No window and no questions. Also `/q`, `/silent`, `/s`. |
| `/allusers` | Install for every account, in Program Files. Needs administrator rights. |
| `/dir "folder"` | A folder other than the standard one. An installed Fish keeps the folder it has. For all users the folder must be under Program Files. |
| `/log "file"` | Write the setup log here instead of the standard place. The Windows Installer log goes beside it, ending `-msi.log`. |
| `/open` | Open Fish afterwards. Without it, unattended setup opens nothing. |
| `/offline` | Never download anything (see *What setup settles by itself*). |
| `/plan` | Check everything setup would check and report it. Nothing is changed. Without `/quiet` the report is shown as well as logged. |
| `/uninstall` | Remove every Fish this run is allowed to remove. |
| `/?` | Show the switches. |

Switches may also be written `--quiet` or `-quiet`, and values as `/dir=folder` or `/dir:folder`.

| Exit code | Meaning |
| --- | --- |
| 0 | Done. For `/uninstall`, also when there was nothing to remove. |
| 3010 | Done, and Windows must be restarted to finish. Setup returns this only when a Fish file really is waiting for a restart. |
| 740 | Administrator rights are needed and this run does not have them. Unattended setup never asks for them. |
| 1602 | The setup window was closed before installing (interactive use only). |
| 1618 | Another installation kept Windows Installer busy for five minutes. |
| 1639 | A switch was not recognised. |
| other | The Windows code of the step that failed. The last lines of the setup log name the step and the path. |

**Detection.** The product code changes with every release; the upgrade code `{55B0674D-E226-46CB-852F-6BEDDD35A74B}` does not. The simplest rule is a file rule: `%ProgramFiles%\Fish\Fish.exe` (or `%LOCALAPPDATA%\Fish\Fish.exe`) with product version at least the one you deployed.

**Example for Intune (Win32 app, system context).** Install `Fish-0.11.0-setup.exe /quiet`, uninstall `Fish-0.11.0-setup.exe /uninstall /quiet`, return codes 0 success and 3010 soft reboot, detection by the file rule above.

### What setup settles by itself

Setup is written not to stop for things it can deal with:

- Fish is running: it is asked to close, so the workspace is saved, and ended if it has not closed in eight seconds. With administrator rights this includes Fish left open in the same folder by another signed-in account.
- Another installation is using Windows Installer: setup waits, up to five minutes.
- A passing failure (a file briefly held by a scanner, Windows Installer 1603): two more attempts.
- Leftover files in Fish's own folder: removed. The previous files are set aside, put back if the installation fails, and deleted once the new copy has been verified. Links are unlinked, never followed.
- The chosen folder belongs to something else: it is left alone and Fish goes into a `Fish` folder inside it, or into the standard folder.
- Windows has Fish on record somewhere other than the folder asked for: setup follows the record and updates that installation. A second installation elsewhere is replaced along with it, with any settings stored inside it moved out of the way and put back. A record whose folder is gone is ignored.
- Windows has lost the installer of the Fish being replaced (error 1612): setup downloads that release's installer from Fish's GitHub releases over HTTPS and uses it only if it is the exact package Windows has on record. For Fish 0.10.4 it must also be byte for byte the published package, and the published installer placed beside setup serves without a download (see *Replacing Fish 0.10.4 without a download*).
- This copy of setup is damaged: setup downloads the published copy of the same version and checks it the same way.
- Windows Installer asks for a restart: setup checks whether any Fish file is actually waiting for one, and reports success when none is.

What can still stop it, each with its own code in the log:

- No administrator rights for an all-users installation (740).
- A download was needed and could not be made: `/offline`, no route to GitHub, or a version that was never published there (1612 or 23). Nothing is changed, and the same setup can be run again once the download is possible.
- A Fish file is genuinely waiting for a restart (3010; the installation itself is complete).
- Fish is open in the same folder under another signed-in account and setup has no administrator rights to close it. Windows Installer then reports files in use (usually 1603, or 3010).
- Settings are stored loose in the program folder of a *second* installation that would be removed, or Windows Installer cannot say whether a record is for one account or all (1610). Both are rare; the log names the folder.

### Replacing Fish 0.10.4 without a download

Setup contains the installer of its own version and no other. Setups from 0.10.5 to 0.10.11 also contained the Fish 0.10.4 installer, about 60 MB, so that a 0.10.4 installation could be replaced even after Windows had lost its own copy of that installer. From 0.11.0 that copy is fetched when it is needed, like the installer of any other release.

Nothing changes on a PC where Windows still has its copy, which is the usual case: updating from 0.10.4 needs no download. Windows loses the copy when its installer cache (`C:\Windows\Installer`) has been cleaned out. On such a PC:

- With a route to GitHub, setup downloads `Fish-0.10.4-setup.exe` from the 0.10.4 release and goes on by itself.
- Without one, or with `/offline`, setup stops with 1612 and changes nothing. Download [`Fish-0.10.4-setup.exe`](https://github.com/tsafago/Fish/releases/tag/v0.10.4) on a PC that can, put it in the same folder as the new setup, under that name, and run the new setup again. No switch is needed, and it works with `/offline` and `/quiet`.

Setup never runs that file. It reads the installer out of it and uses it only if it is byte for byte the package published as Fish 0.10.4; a file with that name that is anything else is ignored and named in the log. The SHA-256 of the published `Fish-0.10.4-setup.exe` is `002c72c4c9e844e6ea5962c50f77513425e5c94a58cd537033ef11d44863f9d9`.

This applies to 0.10.4 only, because it is the one older package whose exact contents setup knows in advance. For every later version the download is the only source. An update that Fish 0.10.4 starts by itself comes from GitHub in any case, so the PC had a route when it began.

## Logs

**Setup** writes one log per run and keeps the previous one beside it as `Fish-setup.previous.log`. It lists every step with its path and result code. The Windows Installer verbose log is next to it as `Fish-setup-msi.log`.

**Fish** writes `%APPDATA%\Fish\logs\fish-0.log` and rotates through five files of 2 MB, about 10 MB at most. With `--data-dir` the log is in that folder's `logs`. To put logs elsewhere, set the environment variable `FISH_LOG_DIR` for the account or the computer.

The log is deliberately detailed: starts and stops, the version and Windows build, which workspace file was read and whether it had to be repaired, each connection (profile name, host address and port, sign-in method, device name) and disconnection with its reason, notices shown in a pane, saves and their timing, update checks, settings imports and exports, kiosk changes, print jobs (the printer, the number of panes and pages and the options chosen), and any unexpected error with its stack trace.

It never contains screen contents, anything typed or printed, passwords, Kerberos tickets or IBM i user names. Web addresses opened from a screen are logged only as "a web link". Ask for `fish-0.log` (and `fish-1.log` if the problem was earlier) when someone reports a problem.

## Updates

Fish checks Fish's GitHub releases when it starts, if **Settings > Updates > Startup checks** is on, and from **Help > Check for updates**. A download is verified against the release's published SHA-256 before anything is run, and the update is installed by the same setup described above. Kiosk mode makes no checks.

- One-account installations update themselves without administrator rights.
- All-users installations need an administrator for every update. Push new releases with your tool.
- To stop the startup check, turn it off in the settings you deploy (next section). There is no machine-wide switch for it yet.

### Updating from a folder instead of GitHub

Fish can take its updates from a folder you keep, on a drive or on a network, instead of from GitHub. That suits a site that holds releases back until it has tried them, or whose PCs cannot reach GitHub. While a folder is set, Fish looks only there. A folder it cannot reach is reported as such; Fish never falls back to GitHub by itself.

**On one PC.** Open **Settings > Updates > Release channel** and hold the **Check for updates** button down for three seconds. The **Update source** window opens. Choose **A folder**, type the folder or use **Browse...**, and **Save**. Fish reads the folder before accepting it; if it cannot, it says why and changes nothing. To go back, hold the button down again, choose **GitHub releases** and **Save**. A click on the button still only checks for updates. The window is in no menu, and cannot be opened in kiosk mode.

**For many PCs.** The choice is the `updates.folder` entry of the settings file: the full path of the folder, for example `\\server\share\Fish updates`, or no entry for GitHub. Put it in the file you deploy (next section).

While a folder is set, **Settings > Updates** says so under the status line: *Updates come only from the folder ..., not from GitHub.*

Setup is separate. The two recovery downloads described under *What setup settles by itself* always come from GitHub; setup does not read the update folder. `/offline` turns them off.

#### What is in the folder

One folder per release, named exactly by its version:

```
\\server\share\Fish updates\
    0.11.0\
        Fish-0.11.0-setup.exe    the setup program, exactly as built
        release.json             its version, channel, size and SHA-256
        release-notes.md         optional; shown in Settings > Updates
    0.11.1\
        ...
```

Fish offers the newest version above the installed one that the person's update channel allows: a release whose `release.json` says `"channel": "beta"` goes to people on **All releases (including betas)**, which is the default, and `"stable"` goes to everyone. The installed version and older ones are never offered. Everything else in the folder is ignored: files, links, and folders with any other name. The name must be the version as written, `0.11.1`, not `v0.11.1` or `Fish 0.11.1`.

`release.json` names no path and no address. Fish builds every path itself, from the folder you chose and the version, so a release cannot point Fish at another file or place.

#### Publishing a release to the folder

`build.ps1 Installer` puts what you need beside the setup it builds:

```
dist\Fish-0.11.0\
    update-share\0.11.0\          the release folder, ready to copy
    Publish-FishUpdate.ps1        copies it to your folder
```

On a PC that can write to your update folder, run this beside them, naming the folder:

```
powershell -ExecutionPolicy Bypass -File .\Publish-FishUpdate.ps1 -Share "\\server\share\Fish updates"
```

It checks the release folder against its `release.json`, copies it to your folder under a temporary name, checks the copy, and only then gives it its real name. Add `-WhatIf` to see what it would do without doing it. Publishing the same release twice changes nothing. A different build of a version that is already there is refused unless you add `-Replace`; prefer a new version number, because PCs that already have that version will not take it again.

You can also copy the `0.11.0` folder there by hand, with Explorer or robocopy. A release is offered only once its `release.json` is there and the setup has the size it states, so a copy in progress is not offered; someone who checks during the copy is told the release is not completely published yet. Do not edit `release.json`, and do not swap the setup for another: a setup that does not match the SHA-256 is refused. Build the release again instead.

To withdraw a release, delete or rename its folder. To make a release folder from a setup you already have, such as one downloaded from GitHub:

```
powershell -ExecutionPolicy Bypass -File scripts\new-update-drop.ps1 -Setup Fish-0.11.0-setup.exe -Output C:\Temp\fish-drop
powershell -ExecutionPolicy Bypass -File .\Publish-FishUpdate.ps1 -Drop C:\Temp\fish-drop -Share "\\server\share\Fish updates"
```

#### Permissions

| Who | Needs on the folder |
| --- | --- |
| Everyone who runs Fish | Read: list the folder, read the files. Nothing more. |
| The people who publish | Modify. |

Fish reads the folder as the signed-in Windows account; no credentials are stored. Keep write access to as few people as you can. Whoever can write to the folder decides what Fish installs (see *What the checks prove*).

#### What people see

| Situation | Settings > Updates says | At startup |
| --- | --- | --- |
| Nothing newer | Fish 0.11.0 is up to date. | nothing |
| A newer release | its version and notes, with **Update...** | a notice with **Update...** |
| The folder's network is away | The update folder cannot be reached. (with what Windows reported) | nothing; logged |
| The account may not read the folder | This account cannot read the update folder. | nothing; logged |
| The folder is gone or renamed | The update folder was not found. | nothing; logged |
| The folder stops answering | The update folder did not answer. (after 20 seconds) | nothing; logged |
| The newest release is still being copied | Fish 0.11.1 is not completely published yet. | nothing; logged |
| The newest release has a damaged `release.json` or the wrong setup | Fish 0.11.1 in the update folder cannot be used. | nothing; logged |

None of these failures is reported as "up to date", none makes Fish look on GitHub, and Fish goes on working as it is. Where the newest release is unfinished or damaged and an older one that is still newer than the installed Fish is complete, that one is offered.

#### What Update does

Fish copies the setup to a temporary folder on the PC and checks it there: its size and SHA-256 against `release.json`, that it is a 64-bit Windows program, and its Authenticode signature if it has one. Only then does it start that local copy. Nothing is ever run from the update folder. Setup then updates Fish as described above and reopens it.

#### What the checks prove

The SHA-256 proves that the setup Fish runs is the one `release.json` describes, complete and unchanged since the release folder was made. It does not prove who made the folder: someone who can write to it can publish their own setup with a `release.json` that matches it. Three things answer that:

- **Permissions on the folder.** Publishing is whatever writing to that folder is. Restrict it.
- **Code signing.** A signed setup carries its publisher's identity wherever it is kept. This build is unsigned (see *Code signing*). Fish accepts an unsigned setup, and refuses one that is signed with a signature Windows does not accept: an altered file, or an untrusted or revoked certificate.
- **The network the PC is on.** For a network folder, Fish asks Windows for it by name wherever the PC is, at startup if startup checks are on. On your own network Windows knows the file server. On someone else's network another computer could answer to that name, and Fish cannot tell it from the real one; nor can it stop Windows offering that computer the account's sign-in. Turn on **Hardened UNC Paths** for the server (Group Policy: Computer Configuration > Administrative Templates > Network > Network Provider, with `RequireMutualAuthentication=1, RequireIntegrity=1`), so that Windows refuses a server it cannot authenticate.

## Deploying settings

Everything a person can set up - profiles, saved layouts, keyboard shortcuts, appearance, update preferences - is one file. Make it once and hand it out:

1. Set Fish up the way you want on one PC.
2. **Settings > General > Workspace maintenance > Settings file > Export...** saves it. The file never contains passwords.
3. On each PC, either choose **Import...** in the same place, or run, as the person who will use Fish and while Fish is closed:

```
"%LOCALAPPDATA%\Fish\Fish-config.cmd" import --file "\\server\share\Fish-settings.xml"
```

`Fish-config.cmd` is in the program folder (`%ProgramFiles%\Fish` for all users). Importing replaces the whole workspace and keeps the previous file beside it as `workspace-before-import-....xml`. It exits 0 on success, 2 when the file is refused (the reason is printed) and 3 when it could not be written. `Fish-config.cmd` can also `export`, `validate` and `apply` an edited file; see `AI-CONFIG.md`.

What does not travel in the file: saved passwords (each person enters theirs once), desktop shortcut files (recreate them from **Settings > Shortcuts**, or deploy the `.lnk` files), and a custom terminal font that is not installed on the other PC, which makes the import refuse the file and say so.

From 0.11.0 **Clickable function-key labels** is on unless a settings file says otherwise. Earlier versions wrote `clickableFunctionKeys` only when it was on, so a file from 0.10 without the entry, deployed or already on a PC, now turns it on. To keep it off, add `clickableFunctionKeys` = `false` to the file you deploy; 0.11.0 writes that entry itself when someone turns the option off. Kiosk mode keeps the labels off regardless.

A settings file with entries Fish cannot read no longer blocks startup: Fish opens with what it can read, uses defaults for the rest, keeps the original beside it and says what it changed.

## Kiosk mode

Kiosk mode is for a station that should only run the sessions you prepared. Turn it on from **Settings > General > Workspace maintenance > Kiosk mode** (asks for an administrator), or from an elevated prompt:

```
"%ProgramFiles%\Fish\Fish.exe" --admin-kiosk enable
"%ProgramFiles%\Fish\Fish.exe" --admin-kiosk disable
```

Create the saved-layout desktop shortcuts first: in kiosk mode Fish opens only from one of those.

While it is on:

- Settings cannot be opened; panes cannot be added, closed, moved, resized or zoomed; profiles cannot be chosen or edited; shortcuts cannot be created or changed.
- Nothing is saved, on exit or otherwise, so every start is the state you prepared. A damaged settings file is read around for that run and left as it is.
- `Fish-config.cmd apply` and `import` are refused, as is importing in Settings.
- No update check runs, and clickable function keys and web links are off.
- Printing is unavailable: no Ctrl+P, no Print in a pane's menu, and the Panes menu commands are disabled. A printer that prints to a file opens a Windows file window, which a locked station should not offer.
- Turning it off, and resetting the workspace, need an administrator.

What it does not do: it is a lock on Fish, not on Windows. `workspace.xml` is an ordinary file in the person's profile, and someone who can run other programs can edit it, or start `Fish.exe --data-dir` with a folder of their own. On a station where that matters, restrict the Windows shell as well (assigned access, AppLocker or similar).

## Printing

**Ctrl+P**, a pane's right-click menu and **Panes > Print active pane... / Print all panes...** open Fish's print window. It lists the printers Windows has for that account, so a printer is made available to Fish the way it is to any other program: install or map it in Windows. There is nothing to configure in Fish, and Fish changes no printer setting.

- A job goes through the Windows spooler under the name `Fish - <profile name>`, or `Fish - <n> panes`. Text is sent as text in the terminal font, so it prints at the printer's own resolution.
- The page is always white. It holds only the cells a pane displays: non-display fields such as passwords are blank, as on screen.
- Paper size and unprintable edges come from the chosen printer; Fish's own margin is 0.4 inch. Until a printer has answered, the preview assumes US Letter.
- **Landscape orientation** turns the page the way a printer does: the screen is drawn sideways on the sheet as it feeds. On paper that is landscape. A printer that writes a file instead, such as Microsoft Print to PDF, therefore produces an upright page with the screen turned on it; rotate the view in the PDF reader.
- The choices made (printer, orientation, centering, arrangement, color) last until Fish is closed. They are not stored in `workspace.xml`, so there is nothing to deploy or lock.
- The log records that a job was sent, to which printer, how many panes and pages, and with which options. It never records what was printed.
- Printing is off in kiosk mode.

## Code signing

This beta is unsigned, so Windows SmartScreen may warn when setup is run by hand, and your software policy may need an exception. The build signs everything once a certificate is supplied, with no other change. On the build machine set:

| Variable | Meaning |
| --- | --- |
| `FISH_SIGN_THUMBPRINT` | Thumbprint of a code-signing certificate in the CurrentUser or LocalMachine `My` store (a token or cloud HSM that exposes one works the same way) |
| `FISH_SIGN_PFX`, `FISH_SIGN_PFX_PASSWORD` | or: a `.pfx` file and its password |
| `FISH_SIGN_TIMESTAMP` | RFC 3161 timestamp server; DigiCert's when unset, `none` for none |

`build.ps1 Package` then signs `Fish.exe`, `fish-native.dll` and the installation scripts, and `build.ps1 Installer` signs the MSI, the verifier inside it and the finished setup. The bundled Java runtime is already signed by its publisher. Check a result with `Get-AuthenticodeSignature`.

Fish's updater runs an installer only after it matches the SHA-256 published with the release, on GitHub or in the `release.json` of an update folder, and at present accepts an unsigned one because releases are unsigned. Once releases are signed, requiring the signature as well is a small change and is recommended. What the check does and does not prove for an update folder is under *Updates > What the checks prove*. The release folder the build makes for an update folder is made from the finished setup, after signing, so its SHA-256 is that of the signed file.

## The script installer

`Install-Fish.ps1` copies a portable image into `%LOCALAPPDATA%\Programs\Fish` (or Program Files with `-AllUsers` from an elevated prompt) without Windows Installer, and `Uninstall-Fish.ps1` removes it. Both take `-Quiet`. Use it where MSI installations are not allowed; otherwise prefer setup, which also handles updates and repairs.
