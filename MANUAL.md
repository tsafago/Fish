# Fish quick guide

## Getting Started

Ask your administrator for your IBM i address and sign-in method. Use Fish on your organization's trusted network or VPN.

1. Open **Edit > Settings > Profiles**. Choose a profile or click **New**.
2. Fill in **Profile name** and **IBM i address**. Leave **Device name** blank unless you were given one.
3. Use Windows sign-in if your administrator set it up. For a password login, choose **Password / manual**.
4. Choose the profile next to **+** in the main window, then click **+** to connect.

If Fish can't connect, check the address and your VPN, then click **Reconnect**.

Open **Help > Tutorials** for an interactive guide. Follow the highlighted control or click **Next** to move on. **Finish** completes the guide; the title-bar **X** ends it early.

Under **Edit > Settings > General**, **Skip the message queue in-use notice** is on by default. This experimental option presses Enter once per connection for the specific English notice that the message queue is allocated to another job, after the host requests input on that display. Other program messages stay on screen.

Under **Edit > Settings > General > Terminal input**, turn on **Automatically reset local input errors** to keep typing after a rejected key, such as a letter in a numeric-only field, Backspace at the start of a field, or Delete in a protected area. Fish briefly shows a notification instead of a Reset button. A paste stops at the first rejected character: what was already entered stays, and Fish doesn't retry or continue the paste. Host errors and host-busy states aren't cleared. This option is off by default.

**Use ACS-style paste** (off by default) overlays clipboard text instead of typing it in sequence. Each clipboard line starts at the original cursor column on the next screen row; CRLF, CR and LF are line breaks. Spaces advance through protected gaps or overwrite a visible input cell, and Tab skips to the next eligible field on that row. Other characters skip protected gaps to the next visible input cell, but never wrap into another screen row. If there is no room, or a field rejects a character, Fish stops and leaves earlier edits in place. Non-display, bypass, selection, continued, signed-numeric and Auto Enter fields are skipped. This is a local overlay, not a full reproduction of IBM ACS paste options; Fish never submits the pasted record for you.

In the same section, **Clickable function-key labels (experimental)** is off by default. When enabled, click an inline button such as `F18 = Review` or a bare `F22` in the active terminal to send that host key without moving the cursor. Fish includes short, clearly separated captions and uses nearby blank space for padding. Editable fields and hidden text are excluded. Drag to select text as usual. Ordinary menu rows do not become buttons.

If Fish leaves that notice on screen, launch with `--diagnose-startup-notice`. Select the affected pane and open **Host > Startup notice diagnostic...** before pressing Enter. The dialog is safe to copy: it contains the reason, display dimensions, field count and input state, not the terminal text or connection identifiers.

## Using the terminal

Click a pane to type. **Tab** moves between host fields; **Enter** sends your entry. If the keyboard locks after a typing mistake, press **Reset**.

If Fish is waiting for the host, three dots appear after about a second. If there is still no response after ten seconds, you can choose **Reconnect** for that pane. Reconnecting ends the current session; Fish never reconnects automatically from this message.

Drag to select text. Right-click for **Copy** and **Paste**. Press **Escape** or click outside the menu to close it.

The waiting dots appear after a short host delay. If the host has still not responded after two minutes, Fish offers **Reconnect** where permitted; it never reconnects automatically from this notice.

Open **Help > Keyboard reference** to find a key or change a shortcut.

## Arranging panes

Click **+** to add a pane. Drag its header to the middle of another pane to swap them, or to an edge to put them side by side. The preview shows where the pane will go. Drag a divider to resize.

Use **Ctrl+Tab** to move to the next pane. Closing a pane disconnects its session.

To keep a session running in its own window, drag its header out of the window and drop it on the desktop. Drag it onto a pane in another Fish window to dock it. **Escape** cancels a drag. Moving the last pane into another window closes the empty window. Windows opened with a separate data directory cannot exchange sessions.

## Desktop shortcuts

Arrange the panes and position the window, then open **Settings > Desktop Shortcuts** and click **Create desktop shortcut**. Double-click the shortcut to reopen that arrangement. New shortcuts remember the window's visible position and size on the same display, including half- and quarter-screen positions, and whether it was maximized. If the display or its scaling changes, Fish fits the window to the available desktop. This restores the window, not Windows Snap Group membership. Return to this tab to rename or delete a shortcut, use a different pane layout, or open it when you sign in to Windows. Key combinations are under **Keyboard Shortcuts**.

## Appearance and updates

In **Settings > Appearance > App theme**, **System** (the default for new workspaces) follows Windows and switches between **Light** and **Dark**. Choose **Light**, **Dark**, or a named theme to keep it regardless of Windows settings. **Dark** uses the former Charcoal colors. Set **Default terminal color** in **Appearance**. Select **Edit color** to reveal the custom hue and hex controls; changing either selects **Custom color**. In **Profiles**, set the selected profile's **Terminal color** and **Terminal effect**, or choose **Use default** to follow Appearance. Existing explicit palettes stay as they are.

The active pane's outline highlights its existing edges without taking up space; you can turn it off in **Appearance**. **Keep a faint cursor while it blinks** is on by default so you can still find the cursor between blinks.

Under **Settings > General > Default Fish shortcut**, choose **Restore the last session** (the default) or a layout made in **Shortcuts**. If the matching Desktop shortcut is missing, Fish restores the last session, or opens one pane if there is no session. Custom layout shortcuts always open their own layout.

**Settings > Updates** checks for a newer Fish and shows what's changed. When Fish opens, it looks for newer minor or major releases. Turn on **Include patch updates in startup checks** if you also want notices for patches on your current release line. **Check for updates** always includes patches in your update channel. Updating closes active sessions; you can also turn off startup checks entirely.
