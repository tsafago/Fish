# Fish

Fish is a keyboard-driven 5250 terminal for Windows 10 and 11 (x64). Open up to eight IBM i sessions in one window.

**[Download Fish 0.10.10 BETA](https://github.com/tsafago/Fish/releases/tag/v0.10.10)** · [Quick guide](MANUAL.md) · [Compatibility and limitations](COMPATIBILITY.md)

## Install

Run the setup executable from your download to install for your Windows account. No administrator access or separate Java installation is required. Existing all-users installations can still be serviced in their original scope.

For a portable copy, extract the Windows x64 ZIP and open `Fish\Fish.exe`. Keep `Fish.exe` with its `app` and `runtime` folders. The release includes SHA-256 checksums. The beta is unsigned; follow your organization's software policy.

Use **Windows Installed apps** for an MSI installation. For a PowerShell installation, use its matching `Uninstall-Fish.ps1`. New uninstallers keep settings, saved layouts and credentials; they do not close running programs or remove other Fish installations. Close the copy of Fish you are uninstalling first.

New installs are for the current Windows account. Existing all-users installs retain their scope for updates, repair and removal. `Install-Fish.ps1` records its files in `.fish-script-image`. A rerun replaces a clean script installation, but refuses a mixed or unidentified folder rather than deleting personal files. Use an empty destination for a fresh current-user install. When the uninstaller finds an older registered script installation without an inventory, it removes the known launchers and leaves unlisted files for manual review. These safeguards do not change previously shipped uninstallers.

If `Fish.exe` reports a missing `app\Fish.cfg`, close Fish and run setup again. You do not need to uninstall first. Setup repairs the installed image and verifies the launcher, config, app and runtime before opening Fish. It keeps its MSI source in `Fish Setup Sources` under Local AppData (Program Files for all-users installs); leave it there for future repairs. Error **1612** means Windows needs the original installation package, not that another installer is busy. The release installer can restore the exact public 0.10.4 MSI offline. Use the portable image if you need Fish immediately.

During servicing, setup leaves unrelated files alone when the verified prior MSI doesn't recursively remove the folder. If a verified installation must be moved out of the way, setup keeps it in a uniquely named sibling folder and doesn't move an active data directory. Setup won't replace an unverified installation or follow linked paths. For a recognized incomplete, unregistered copy in the standard per-user Fish folder, **Set aside** asks before moving it. If installation fails and the destination is clear, setup restores the old folder; otherwise it keeps the backup and reports its location.

If setup pauses, use **Retry** after closing Fish or other software using its files. **Copy details** gives you the exact step, path and Windows code without asking you to delete anything.

## Use Fish

Open **Edit > Settings > Profiles**, enter your host address, then choose the profile beside **+** and click **+**. Use **Help > Quick guide** for the basics or **Help > Keyboard reference** for your current shortcuts. Run `Fish.exe --demo` to try a local sample without connecting to an IBM i.

Use **Settings > Updates** to check for a new version, including patches. Startup checks skip patches on the installed release line unless you opt in. Back up `workspace.xml` before a downgrade. Existing desktop shortcuts still open their saved pane arrangements.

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
.\build.ps1 Package   -ImageDirectory dist\Fish-0.10.10\Fish
.\build.ps1 Installer -ImageDirectory dist\Fish-0.10.10\Fish
```

`Package` creates a self-contained app image. `Installer` adds setup, portable ZIP, installation scripts and checksums beside it. Standalone setup follows Windows; in-app updates follow Fish's active light or dark theme. To preview the update window without installing anything, run `Fish-0.10.10-setup.exe --preview-update dark`.

The [configuration reference](AI-CONFIG.md) documents the offline `--config` CLI. `src\fish` contains the Java application; `src\core-adapter` integrates TN5250J and `src\native` contains the Windows bridges and setup. See [DESIGN.md](DESIGN.md) for implementation details.

GPL-2.0-or-later, with no warranty. Keep the matching source, notices and bundled runtime legal directory with redistributed builds. See [LICENSE](LICENSE) and [NOTICE](NOTICE). Real IBM i/ACS interoperability and domain sign-in are not certified.
