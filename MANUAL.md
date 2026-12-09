# Fish quick guide

## Getting Started

Ask your administrator for your IBM i address and sign-in method. Use Fish on your organization's trusted network or VPN.

1. Open **Edit > Settings > Profiles** (or **Session > Profiles...**). Choose a profile or click **New profile**. Drag a profile to reorder the list; point at one and click the bin to delete it.
2. Fill in **Profile name** and **IBM i address**. Leave **Device name** blank unless you were given one.
3. Use Windows sign-in if your administrator set it up. For a password login, choose **Password / manual**.
4. Choose the profile next to **+** in the main window, then click **+** to connect.

If Fish can't connect, check the address and your VPN, then click **Reconnect**.

Open **Help > Tutorials** for an interactive guide. Follow the highlighted control or click **Next** to move on. **Finish** completes the guide; the title-bar **X** ends it early.

Under **Edit > Settings > General > When Fish opens**, **Skip the message queue in-use notice** is on by default. This experimental option presses Enter once per connection for the specific English notice that the message queue is allocated to another job, after the host requests input on that display. Other program messages stay on screen.

Under **Edit > Settings > General > Terminal input**, turn on **Automatically reset local input errors** to keep typing after a rejected key, such as a letter in a numeric-only field, Backspace at the start of a field, or Delete in a protected area. Fish briefly shows a notification instead of a Reset button. A paste stops at the first rejected character: what was already entered stays, and Fish doesn't retry or continue the paste. Host errors and host-busy states aren't cleared. This option is off by default.

**Keyboard buffering** is on by default. You can type, navigate, and press Enter or function keys while a connected host is busy. Fish holds up to 256 keystrokes in that pane and replays them in order when the host requests input. Fish discards the buffer on an input error, overflow, disconnect, or when you turn the setting off. Clipboard pastes and app shortcuts aren't buffered.

**Double-click to send Enter** is off by default. Double-click a terminal cell to place the cursor there and send Enter when the host is ready. This doesn't queue clicks or change how function-key buttons work.

**Use ACS-style paste** (off by default) overlays clipboard text instead of typing it in sequence. Each clipboard line starts at the original cursor column on the next screen row; CRLF, CR and LF are line breaks. Spaces advance through protected gaps or overwrite a visible input cell, and Tab skips to the next eligible field on that row. Other characters skip protected gaps to the next visible input cell, but never wrap into another screen row. If there is no room, or a field rejects a character, Fish stops and leaves earlier edits in place. Non-display, bypass, selection, continued, signed-numeric and Auto Enter fields are skipped. This is a local overlay, not a full reproduction of IBM ACS paste options; Fish never submits the pasted record for you.

In the same section, **Clickable function-key labels (experimental)** is off by default. When enabled, click an inline button such as `F18 = Review` or a bare `F22` in the active terminal to send that host key without moving the cursor. Fish includes short, clearly separated captions and uses nearby blank space for padding. Editable fields and hidden text are excluded. Drag to select text as usual. Ordinary menu rows do not become buttons.

**Open web links with a click** is on by default. An `http`, `https` or `www` address in host text is underlined while the pointer is over it; click it once to open it in your default browser. Nothing is sent to the host. Addresses you type into an input field, hidden text and anything that is not a web address are left alone, and dragging across an address still selects text. The click that brings an inactive pane forward does not also open a link.

If Fish leaves that notice on screen, launch with `--diagnose-startup-notice`. Select the affected pane and open **Host > Startup notice diagnostic...** before pressing Enter. The dialog is safe to copy: it contains the reason, display dimensions, field count and input state, not the terminal text or connection identifiers.

## Using the terminal

Click a pane to type. **Tab** moves between host fields; **Enter** sends your entry. If a typing mistake or a host-rejected function key locks the terminal, use the **Reset** button or press **Tab**, **Enter**, or your Reset shortcut. This clears the error without submitting or retrying buffered keystrokes.

Drag to select text. Right-click for **Copy** and **Paste**. Press **Escape** or click outside the menu to close it.

If Fish is waiting for the host, three dots appear after about a second. Reset does not unlock a real host wait. Choose **Session > Reconnect** if you do not want to wait, or use the pane's **Reconnect** button when it appears after two minutes, where permitted. Reconnecting ends the session and discards unsent input.

Open **Help > Keyboard reference** to find a key or change a shortcut.

## Arranging panes

Click **+** to add a pane. Drag its header to the middle of another pane to swap them, or to an edge to put them side by side. The preview shows where the pane will go. Drag a divider to resize.

Use **Ctrl+Tab** to move to the next pane. Closing a pane disconnects its session.

To keep a session running in its own window, drag its header out of the window and drop it on the desktop. Drag it onto a pane in another Fish window to dock it. **Escape** cancels a drag. Moving the last pane into another window closes the empty window. Windows opened with a separate data directory cannot exchange sessions.

## Desktop shortcuts

Arrange the panes and position the window, then open **Settings > Desktop Shortcuts** and click **Create desktop shortcut**. Double-click the shortcut to reopen that arrangement. New shortcuts remember the window's visible position and size on the same display, including half- and quarter-screen positions, and whether it was maximized. If the display or its scaling changes, Fish fits the window to the available desktop. This restores the window, not Windows Snap Group membership. Return to this tab to rename or delete a shortcut, use a different pane layout, or open it when you sign in to Windows. Key combinations are under **Keyboard Shortcuts**.

## Appearance and updates

In **Settings > Appearance > Window appearance**, **System** (the default for new workspaces) follows Windows and switches between **Light** and **Dark**. Choose **Light**, **Dark**, or a named theme to keep it regardless of Windows settings. **Dark** uses the former Charcoal colors. Set **Default terminal color** in **Appearance > Terminal colors**. Drag the **Custom color** strip to pick any hue; doing so selects **Custom color**. In **Profiles**, set the selected profile's **Terminal color** and **Terminal effect**, or choose **Use default** to follow Appearance. **Terminal preview** shows the colors you will get, in both places. Existing explicit palettes stay as they are.

The active pane's outline highlights its existing edges without taking up space; you can turn it off in **Appearance**. **Keep a faint cursor while it blinks** is on by default so you can still find the cursor between blinks.

Under **Settings > General > When Fish opens**, use **Default Fish shortcut** to restore the last session (the default) or a layout made in **Desktop Shortcuts**. If the matching Desktop shortcut is missing, Fish restores the last session, or opens one pane if there is no session. Custom layout shortcuts always open their own layout.

If Fish finds entries it cannot read in its settings file, it opens with everything it could read and uses the default for the rest. A notice in the window says how many settings were reset: **Details** lists them and shows where the original file was kept, and **Don't show again** stops the notice. You can turn it back on with **Tell me when settings had to be repaired** in the same section.

To back up your profiles, shortcuts and settings, or take them to another computer, use **Settings > General > Workspace maintenance > Settings file**. **Export...** saves them as one file; **Import...** replaces the current ones with a file you exported, after asking, and keeps a copy of what you had. Passwords are never in the file. Fish closes after importing; open it again to use the new settings.

If something goes wrong, Fish keeps a log in the `logs` folder beside its settings (`%APPDATA%\Fish\logs`). It records what Fish did and any error, never what was on the screen or what you typed. Your support contact may ask for `fish-0.log`.

**Settings > Updates > Release channel** lets you choose eligible releases, check for a newer Fish and read release notes. Under **Startup checks**, turn on **Include patch updates in startup checks** if you want notices for patches on your current release line, or turn off startup checks entirely. **Check for updates** always includes patches in your update channel. Updating closes active sessions.
