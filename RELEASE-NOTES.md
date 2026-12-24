## Fish 0.11.0 beta

- **Printing.** **Ctrl+P**, **Print...** in a pane's right-click menu, and **Panes > Print active pane... / Print all panes...** open a print window with the printers set up in Windows and a preview. A page is the screen's text in black on white from the top of the sheet. Options: landscape, centered, several panes per page, panes as arranged in Fish, and the pane's colors instead of monochrome. The paper is always white.
- **System Request** (**Shift+Escape**) is sent at once. Fish no longer asks for an option first.
- **Tab** after an input error clears it and moves to the next field, as on a 5250 display. Enter and Reset still only clear it.
- **Clickable function-key labels are on by default.** Fish 0.10 saved this choice only when it was turned on, so a workspace in which it was off, whether never used or turned off again, opens with it on once. Turn it off under **Settings > General > Terminal input**; from now on that choice is saved and kept.
- **Key combinations** are added in one step: **Record key combination...**, press the keys anywhere in the window, **Add**. It is assigned and saved, with nothing further to press.
- **Updates from a folder.** Fish still updates from GitHub. A site that keeps its own update folder can point Fish at it instead; the administrator guide says how.
- **Setup is about 60 MB smaller.** It no longer contains a copy of the Fish 0.10.4 installer. Updating from 0.10.4 works as before. Only where Windows has lost its own copy of that installer does setup now download it, or use the published `Fish-0.10.4-setup.exe` placed in the same folder; the administrator guide has the details.
- Host keys moved: **Reset**, **Attention** and **System Request** are at the end of the **Inserts** menu, with **Send host key...**. The Host menu and Last pane notice are gone.
- Terminal colors are truer. A custom color is used as picked when it is readable; red on a dark theme is red, not pink.
- Profiles: rows show the name only, deleting no longer asks, and a profile named after a color follows its name when renamed until you choose a color yourself.
- The pane header and footer state each fact once.
- Gradient backgrounds no longer run through fields, buttons and lists.
- Selecting text over a clickable function key keeps the key's look, and the selection box has rounded corners.
- In Settings, the back and forward buttons of a mouse retrace the pages you visited.
