# Fish for administrators

What you need to install, update, configure and support Fish on managed Windows PCs.
The commands here are for Fish 0.10.11 beta; replace the version in file names as releases change.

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
Fish-0.10.11-setup.exe /quiet                  install or update; one account, or all users when run as SYSTEM
Fish-0.10.11-setup.exe /quiet /allusers        install or update for all users (administrator)
Fish-0.10.11-setup.exe /uninstall /quiet       remove Fish; settings are kept
Fish-0.10.11-setup.exe /plan /quiet            report what setup would do; change nothing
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

**Example for Intune (Win32 app, system context).** Install `Fish-0.10.11-setup.exe /quiet`, uninstall `Fish-0.10.11-setup.exe /uninstall /quiet`, return codes 0 success and 3010 soft reboot, detection by the file rule above.

### What setup settles by itself

Setup is written not to stop for things it can deal with:

- Fish is running: it is asked to close, so the workspace is saved, and ended if it has not closed in eight seconds. With administrator rights this includes Fish left open in the same folder by another signed-in account.
- Another installation is using Windows Installer: setup waits, up to five minutes.
- A passing failure (a file briefly held by a scanner, Windows Installer 1603): two more attempts.
- Leftover files in Fish's own folder: removed. The previous files are set aside, put back if the installation fails, and deleted once the new copy has been verified. Links are unlinked, never followed.
- The chosen folder belongs to something else: it is left alone and Fish goes into a `Fish` folder inside it, or into the standard folder.
- Windows has Fish on record somewhere other than the folder asked for: setup follows the record and updates that installation. A second installation elsewhere is replaced along with it, with any settings stored inside it moved out of the way and put back. A record whose folder is gone is ignored.
- Windows has lost the installer of the Fish being replaced (error 1612): setup downloads that release's installer from Fish's GitHub releases over HTTPS and uses it only if it is the exact package Windows has on record.
- This copy of setup is damaged: setup downloads the published copy of the same version and checks it the same way.
- Windows Installer asks for a restart: setup checks whether any Fish file is actually waiting for one, and reports success when none is.

What can still stop it, each with its own code in the log:

- No administrator rights for an all-users installation (740).
- A download was needed and could not be made: `/offline`, no route to GitHub, or a version that was never published there (1612 or 23).
- A Fish file is genuinely waiting for a restart (3010; the installation itself is complete).
- Fish is open in the same folder under another signed-in account and setup has no administrator rights to close it. Windows Installer then reports files in use (usually 1603, or 3010).
- Settings are stored loose in the program folder of a *second* installation that would be removed, or Windows Installer cannot say whether a record is for one account or all (1610). Both are rare; the log names the folder.

## Logs

**Setup** writes one log per run and keeps the previous one beside it as `Fish-setup.previous.log`. It lists every step with its path and result code. The Windows Installer verbose log is next to it as `Fish-setup-msi.log`.

**Fish** writes `%APPDATA%\Fish\logs\fish-0.log` and rotates through five files of 2 MB, about 10 MB at most. With `--data-dir` the log is in that folder's `logs`. To put logs elsewhere, set the environment variable `FISH_LOG_DIR` for the account or the computer.

The log is deliberately detailed: starts and stops, the version and Windows build, which workspace file was read and whether it had to be repaired, each connection (profile name, host address and port, sign-in method, device name) and disconnection with its reason, notices shown in a pane, saves and their timing, update checks, settings imports and exports, kiosk changes, and any unexpected error with its stack trace.

It never contains screen contents, anything typed, passwords, Kerberos tickets or IBM i user names. Web addresses opened from a screen are logged only as "a web link". Ask for `fish-0.log` (and `fish-1.log` if the problem was earlier) when someone reports a problem.

## Updates

Fish checks Fish's GitHub releases when it starts, if **Settings > Updates > Startup checks** is on, and from **Help > Check for updates**. A download is verified against the release's published SHA-256 before anything is run, and the update is installed by the same setup described above.

- One-account installations update themselves without administrator rights.
- All-users installations need an administrator for every update. Push new releases with your tool.
- To stop the startup check, turn it off in the settings you deploy (next section). There is no machine-wide switch for it yet.

An update source inside your network, and a policy to turn off in-app updating, are planned but not part of this release.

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
- Turning it off, and resetting the workspace, need an administrator.

What it does not do: it is a lock on Fish, not on Windows. `workspace.xml` is an ordinary file in the person's profile, and someone who can run other programs can edit it, or start `Fish.exe --data-dir` with a folder of their own. On a station where that matters, restrict the Windows shell as well (assigned access, AppLocker or similar).

## Code signing

This beta is unsigned, so Windows SmartScreen may warn when setup is run by hand, and your software policy may need an exception. The build signs everything once a certificate is supplied, with no other change. On the build machine set:

| Variable | Meaning |
| --- | --- |
| `FISH_SIGN_THUMBPRINT` | Thumbprint of a code-signing certificate in the CurrentUser or LocalMachine `My` store (a token or cloud HSM that exposes one works the same way) |
| `FISH_SIGN_PFX`, `FISH_SIGN_PFX_PASSWORD` | or: a `.pfx` file and its password |
| `FISH_SIGN_TIMESTAMP` | RFC 3161 timestamp server; DigiCert's when unset, `none` for none |

`build.ps1 Package` then signs `Fish.exe`, `fish-native.dll` and the installation scripts, and `build.ps1 Installer` signs the MSI, the verifier inside it and the finished setup. The bundled Java runtime is already signed by its publisher. Check a result with `Get-AuthenticodeSignature`.

Fish's updater runs an installer only after it matches the SHA-256 published with the release, and at present accepts an unsigned one because releases are unsigned. Once releases are signed, requiring the signature as well is a small change and is recommended.

## The script installer

`Install-Fish.ps1` copies a portable image into `%LOCALAPPDATA%\Programs\Fish` (or Program Files with `-AllUsers` from an elevated prompt) without Windows Installer, and `Uninstall-Fish.ps1` removes it. Both take `-Quiet`. Use it where MSI installations are not allowed; otherwise prefer setup, which also handles updates and repairs.
