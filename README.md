# Fish

Fish is a keyboard-driven 5250 terminal for Windows 10 and 11 (x64). Open up to eight IBM i sessions in one window.

**[Download Fish 0.11.0 BETA](https://github.com/tsafago/Fish/releases/tag/v0.11.0)** · [Quick guide](MANUAL.md) · [Compatibility and limitations](COMPATIBILITY.md)

## Install

Run the setup executable from your download to install for your Windows account. No administrator access or separate Java installation is required. Existing all-users installations can still be serviced in their original scope.

For managed PCs, setup also runs unattended: `Fish-0.11.0-setup.exe /quiet` installs or updates with no window and reports the result as its exit code, `/allusers` installs for every account, and `/uninstall /quiet` removes Fish while keeping settings. Switches, exit codes, log locations, deploying settings, kiosk mode and code signing are in the [administrator guide](ADMIN.md).

For a portable copy, extract the Windows x64 ZIP and open `Fish\Fish.exe`. Keep `Fish.exe` with its `app` and `runtime` folders. The release includes SHA-256 checksums. The beta is unsigned; follow your organization's software policy.

Use **Windows Installed apps** for an MSI installation. For a PowerShell installation, use its matching `Uninstall-Fish.ps1`. New uninstallers keep settings, saved layouts and credentials; they do not close running programs or remove other Fish installations. Close the copy of Fish you are uninstalling first.

New installs are for the current Windows account unless an administrator asks for all users (`/allusers`, or setup run by the SYSTEM account). Existing all-users installs retain their scope for updates, repair and removal. `Install-Fish.ps1` records its files in `.fish-script-image`. A rerun replaces whatever an earlier Fish left in its folder, with or without an inventory, and closes that copy of Fish first if it is running. A folder that is not recognisably Fish's is left exactly as it is: Fish is installed in a `Fish` folder inside it. When the uninstaller finds an older registered script installation without an inventory, it removes the known launchers and leaves unlisted files for manual review. These safeguards do not change previously shipped uninstallers.

If `Fish.exe` reports a missing `app\Fish.cfg`, close Fish and run setup again. You do not need to uninstall first. Setup repairs the installed image and verifies the launcher, config, app and runtime before opening Fish. It keeps its MSI source in `Fish Setup Sources` under Local AppData (Program Files for all-users installs); leave it there for future repairs. Error **1612** means Windows needs the original installation package, not that another installer is busy. When Windows has lost the original installer of the Fish being replaced, setup downloads that release's published installer and uses it only if it is the exact package. Setup carries no older installer of its own. On a PC that still has Fish 0.10.4 and cannot reach GitHub, put the published `Fish-0.10.4-setup.exe` in the same folder as the new setup and run setup again; the [administrator guide](ADMIN.md#replacing-fish-0104-without-a-download) has the details. Use the portable image if you need Fish immediately.

Setup settles what it can by itself instead of stopping to ask. It closes a running copy of the Fish it is replacing (asking it to close first, so the workspace is saved), waits while another installation is using Windows Installer, and tries again after a passing failure. Leftover files in Fish's own folder are removed: the standard location, the registered location, or a folder that holds a Fish image. The previous files are set aside during the install, put back if it fails, and deleted once the new copy has been verified. Links are unlinked, never followed. A folder holding Fish settings (`workspace.xml`) is never deleted, wherever it is. A folder that belongs to something else is not touched; Fish is installed in a new folder inside it. An existing `Fish` shortcut that points elsewhere is kept under the name `Fish (before setup)`.

Setup also settles what used to be left to you. When Windows has Fish on record in another folder, setup follows the record and updates that installation instead of stopping. When Windows has lost the installer of the Fish it is replacing, or this copy of setup is damaged, setup downloads the published installer and uses it only if it is exactly the package expected (`/offline` turns downloading off). When Windows Installer asks for a restart, setup checks whether any Fish file is really waiting for one. With administrator rights it also closes Fish left open in the same folder by another signed-in account. It never asks for administrator rights it was not started with.

What can still stop it: an all-users installation without administrator rights, a download that was needed and could not be made, and a Fish file that is genuinely waiting for a restart (the installation is complete, and setup says to restart). Setup writes every step to `%TEMP%\Fish-setup.log`; **Details** shows where, and **Copy details** gives you the exact step, path and Windows code.

## Updates

Fish checks its GitHub releases for a newer version when it starts and from **Settings > Updates**, and installs one only when you ask. A site that would rather serve updates from a folder of its own can point Fish at it; Fish then looks only there. How to choose the folder, what goes in it and what each message means are in the [administrator guide](ADMIN.md#updates).

## Use Fish

Open **Edit > Settings > Profiles**, enter your host address, then choose the profile beside **+** and click **+**. Use **Help > Quick guide** for the basics or **Help > Keyboard reference** for your current shortcuts. **Ctrl+P** prints the active pane. Run `Fish.exe --demo` to try a local sample without connecting to an IBM i.

Use **Settings > Updates** to check for a new version, including patches. Startup checks skip patches on the installed release line unless you opt in. Back up `workspace.xml` before a downgrade. Existing desktop shortcuts still open their saved pane arrangements.

If `workspace.xml` has missing or unreadable entries, Fish still opens: it keeps everything it can read, uses the default for the rest, and saves an untouched copy of the file beside it as `workspace-recovery-<id>.xml`. A notice says what was reset; **Details** lists each change and **Don't show again** (or **Settings > General > When Fish opens > Tell me when settings had to be repaired**) turns the notice off. A file from a different Fish version, or one that is not a settings file at all, still asks what you want to do.

### Connection security

Fish uses plain TN5250 for the terminal. With password sign-in, both typed and automatic sign-in passwords can be read on the network. On an IBM i already configured for Kerberos, choose **Windows Kerberos** to send a service ticket instead of a password. Kerberos authenticates the sign-in; it does not encrypt the terminal session.

[IBM i Access Client Solutions](https://www.ibm.com/support/pages/how-configure-ibm-i-access-client-solutions-client-use-tlsssl) normally inherits the system connection setting: plain Telnet usually uses port 23; TLS usually uses port 992 and needs a TLS-enabled server and a trusted certificate. [IBM also supports TN5250E password substitution](https://www.ibm.com/docs/it/i/7.2.0?topic=security-controlling-telnet-access) on compatible hosts. It protects the automatic sign-in password, not the session; Fish does not implement that substitution. There is no client-only upgrade to an encrypted session on a plain Telnet endpoint. Use a trusted network, or a VPN that covers the route to the host. For end-to-end encryption, use a TLS-capable client with a TLS-enabled IBM i.

## Build and test

Start with `Setup-Fish.cmd` in the complete source download, or clone this repository with its submodule. The build uses the pinned JDK 25, OpenJFX 25 and Windows toolchain in `tools.psd1`.

```powershell
.\scripts\bootstrap.ps1
.\build.ps1 Maintenance
.\build.ps1 Check
.\build.ps1 Test
.\build.ps1 Check -KeepGoing   # run every fixture and list all failures at the end
.\build.ps1 Package   -ImageDirectory dist\Fish-0.11.0\Fish
.\build.ps1 Installer -ImageDirectory dist\Fish-0.11.0\Fish
```

`Package` creates a self-contained app image. `Installer` adds setup, portable ZIP, installation scripts and checksums beside it. Standalone setup follows Windows; in-app updates follow Fish's active light or dark theme. To preview the update window without installing anything, run `Fish-0.11.0-setup.exe --preview-update dark`.

The [configuration reference](AI-CONFIG.md) documents the offline `--config` CLI. `src\fish` contains the Java application; `src\core-adapter` integrates TN5250J and `src\native` contains the Windows bridges and setup. See [DESIGN.md](DESIGN.md) for implementation details.

GPL-2.0-or-later, with no warranty. Keep the matching source, notices and bundled runtime legal directory with redistributed builds. See [LICENSE](LICENSE) and [NOTICE](NOTICE). Real IBM i/ACS interoperability and domain sign-in are not certified.
