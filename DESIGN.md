---
name: Fish
description: A host-first, flat native terminal workspace.
colors:
  terminal-bg: "#101213"
  panel-bg: "#171a1c"
  divider: "#38464d"
  text: "#dde3e5"
  muted: "#b1c1c9"
  focus: "#87bbc8"
  error: "#ffa3a3"
typography:
  body:
    fontFamily: "Segoe UI"
    fontSize: "12px"
    fontWeight: 400
  terminal:
    fontFamily: "Cascadia Mono, Consolas, Monospaced"
    fontSize: "16px"
    fontWeight: 400
  status:
    fontFamily: "Consolas"
    fontSize: "11px"
    fontWeight: 400
components:
  pane-header:
    backgroundColor: "{colors.terminal-bg}"
    textColor: "{colors.muted}"
    height: "25px"
---

# Design System: Fish

## Overview

The user's pinned reference is the visual authority: near-black flat split
panes, thin dividers, compact headers and crisp monospace host text.
The terminal presentation space owns the window. Application controls remain
secondary; there are no promotional surfaces, dashboard cards or AI controls.

The integrated caption controls occupy a full-width drag strip with no title,
icon or bottom rule. Navigation and page content begin together below it: the
first category aligns with the active page heading, and save status sits at the
foot of the rail. The rail surface and its single divider extend through the
caption strip. Regular-weight page and section headings use size and spacing
rather than bold type to establish hierarchy.

On Windows, OpenJFX leaves a standalone window's initial native background
unset even when its JavaFX scene has a fill. Dark Settings supplies its dialog
color for that first native erase, then removes the brush so ordinary resizing
is painted by JavaFX. Opening Settings does not change window opacity or delay focus.
Menus, chrome, dialog surfaces and the Settings rail transition from a light upper-left
corner to a darker lower-right corner. That gradient belongs to window surfaces only:
fields, buttons, lists and the drop-down of a field are controls and keep one flat color
(`-fish-field`, `-fish-hover`) whether or not gradients are on. The surface gradients toggle
persists across built-in themes.
The 5250 grid always has a solid background. Scrollbars sit outside the form gutter.

## Colors

`AppTheme` supplies complete Dark (persisted as Charcoal), Graphite, Midnight, Paper, OLED,
OLED Amber, High Contrast, High Contrast Light, Lagoon, Afterglow and Eye Saver token sets;
`ColorRole` inventories every semantic UI, host, effect and logo RGB role.
`ColorTheme` supplies complete named maps; `Ui` applies them to every owned UI route.
**Default terminal color** in **Settings > Appearance** sets the shared palette and always previews the generated ink. The **Custom color** row is always present: its hue slider applies on every movement, not on release, and choosing a hue selects **Custom color**. A color is chosen on the strip alone; there is no hex field, in Appearance or in Profiles. **Settings > Profiles** owns overrides and effects, and shows the same **Terminal preview** (`PalettePreview`) for the selected profile. A profile whose color is still the one its name gives it (`Profile.seedPalette`, "Use default" for a name that names none) follows a rename, at creation and afterwards; a color chosen by hand is never changed by renaming. `HostPalette.fromPrimaryColor` uses a picked color exactly when its contrast on the theme background is within range, and otherwise moves only its lightness (raising saturation when it must lighten on a dark theme, so red does not turn pink) to reach at least 4.6:1, above WCAG AA.
Every setting in **Settings** is one row built by `SettingRows`: title on the left, a dotted leader, the control on the right edge of one shared content column. On/off settings are switches, never checkboxes; no label sits above its field; settings that only apply while another is on are indented beneath it and shown only then; a search or password field keeps its icon inside the field. A new setting uses `SettingRows.row`, `toggle` or `action` rather than its own layout. An icon button (`Ui.iconButton`) is a 24 px square with one corner radius; hover and pressed fill it evenly, and keyboard focus draws a ring on all four sides that never changes its size. Deleting a profile is immediate; nothing in Settings asks for confirmation of an action that its own controls can redo. Settings keeps a browser-style history of the pages and topics visited, which the back and forward mouse buttons step through. Settings pages join the window when first opened, so opening Settings styles one page instead of six.
Fish logs through `fish.Log` to a rotating file beside the workspace (five files of 2 MB). `Log.info` is for steps worth seeing in every log, `Log.detail` for the finer grain that makes a hard problem traceable, `Log.warn` and `Log.error` for failures; say what happened and never pass screen contents, typed text, passwords or IBM i user names. Settings travel between computers as one file: `Configuration.snapshot` writes it and `Configuration.candidate` reads and validates it, for the Settings buttons and the `--config import` command alike.
Fish updates from its GitHub releases unless a person has chosen an update folder (`UpdateSettings.folder`, the `updates.folder` entry); the two are never mixed, and a folder that cannot be reached is reported, not answered from GitHub. The choice has no row in Settings: holding **Check for updates** down for three seconds (`PressAndHold`) opens **Update source** (`UpdateSourceDialog`), which accepts a folder only after reading it. A hold is never also a click, and a click never opens the window. From GitHub, `Updates` follows only the fixed repository's feed and asset addresses. In a folder, a release is a folder named by its version, and `Updates` builds every path from that version, so `release.json` supplies only facts to check (channel, size, SHA-256) and never a location. From either place the setup is staged locally, matched to its published size and SHA-256 and inspected before it is run. `Updates.Problem` names each way a folder check can fail; a failure is never shown as "up to date". Fixtures answer GitHub from memory through `Updates.Transport` and read scratch folders through `Updates.at`; under `-Dfish.testMode=true` the default `Updates()` looks nowhere. Rehearse a folder release end to end with `scripts\test-update-share.ps1`. Setup's own recovery downloads use GitHub only.
On/off choices that apply to every window live in one record, `StateStore.Options`. Adding one is a component, a default and a table entry there, a switch in `Preferences`, and its effect in `Workspace.options`; reading, writing, the known-key list and sharing between windows follow from the table. Workspace readers name the entry they could not use (`StateStore.Problem`), which is what lets `WorkspaceRepair` fix a damaged file one entry at a time instead of discarding it.
`Ui` generates live JavaFX CSS stylesheets (`data:text/css;base64,...`) from semantic color tokens for all scenes, controls, popups, scrollbars and split dividers. `HostPalette` defines
sixteen host colors independently, including darker foregrounds for Paper.
Never collapse host color, reverse, underline, blink or non-display distinctions
into an application accent. Twelve workstation palettes alter restrained
entries, not the terminal's attribute semantics.
An active custom theme owns all sixteen host slots; a built-in app theme leaves
the profile palette in charge. Selection/cursor, six gradient stops, glow,
active tint and header/footer/status colors have separate roles. Structure > Divider
is the single color for every owned structural edge, including optional window/pane
outlines; old LINE/OUTLINE roles link to the saved Divider on version-6 migration.

## Typography

Native controls use regular Segoe UI with Windows desktop font-rendering hints.
Terminal fonts are discovered fixed-width families or a validated local TTF/OTF.
Choices are workspace-wide; glyph coverage and cell widths are checked for the
current code pages. A missing file produces an explicit temporary fallback,
not loss of the saved choice. Fonts are not uploaded or bundled with releases.
Each glyph is positioned on a host cell; proportional text layout must never
replace the fixed grid. Fit derives font size continuously from the actual pane and host
dimensions at `1/16px` fractional grid precision with deadband hysteresis so live resizing
grows smoothly without discrete 80px jumps or snap-back oscillation. Glyphs are rasterized from
`0.5px` physical ClearType font strikes (`VALUE_TEXT_ANTIALIAS_LCD_HRGB`) and blitted at exact
integer-snapped physical column/row coordinates (`Math.rint(col * baseWidth)`), never bilinearly scaled. Manual zoom uses the 16px base and scrolling.

## Layout

The demo's reference composition is one large left pane and two stacked right
panes. Persistent canonical slots support 1-8 sessions: full, halves, equal thirds,
a half and opposite-axis pair, quadrants, then each quadrant splits at most once.
Structural adds/moves rebalance; intentional reasonable divider resizing persists
between structural changes. No recursive slivers, unequal strip defaults or deep
nesting. With two/three panes an outer-window band selects whole placement:
cross a full half intact with its opposite pair, or extend aligned panes into
equal thirds. With four panes the outer band promotes a quarter to a full side
with three equal strips opposite; a local edge restores paired quadrants. The
band occupies at most 16% of the hovered pane on each axis so its local edge
and center remain available. With five to eight panes all edges operate
on quadrant slots (fill half-slots or swap/reorient existing ones). Centers swap.
Binary containers are implementation details, never unrestricted subdivisions.
A shaded projected result precedes a valid drop; invalid/minimum-size/self/outside
drops do not move anything. Preview labels distinguish Window and Pane, and shade
the actual reflow. Arrange pane offers both target scopes; Undo restores moves.
A divider places sibling panes flush (0px gap) with a
6px transparent draggable hit target and paints a single device-pixel-snapped 1-physical-pixel hairline.
In-scene mouse press/drag/release drives live dock previews without Win32 OLE modal drag loops.
Headers are 25px high with 8px
horizontal insets. Display origins retain at least 12px horizontal and 10px
vertical padding. Resizing does not resize the host's presentation space.
The main window uses JavaFX 25 `StageStyle.EXTENDED`: one 34px dark title/menu row replaces the native
titlebar and separate menu row. The draggable title area stays empty between
menus, the unified `[Profile ▾ | +]` split-pill, and three 36px window controls.
The left-facing mark is a low, angular lozenge with two open tail tips on the
right. One rounded stroke crosses once; there is no eye or connecting tail edge.
A 2.6/34 stroke, uniform scale and the same geometry supply titlebar,
runtime/taskbar and multi-resolution Windows executable icons. The titlebar alone
uses a 27x20 drawing viewport inside its unchanged 48x30 focus/click target.
Its compact mode follows measured menu/action widths while reserving a drag area.
The borderless mark is a focusable button with balanced insets and keyboard
focus indication as a subtle underline, never a mouse-click box. Single clicks toggle the active preset's persistent Flux (animated)/None
effect; mouse release and keyboard Space are immediate. A double-click's second
activation returns to the preceding effect; dragging never activates.
No logo shimmer remains.
The titlebar is 34 logical pixels tall, with comfortable menu pill spacing, a unified 26px
rounded split-pill pairing the profile selector and `+` button, and all controls centered in its actual
layout; native hit regions follow those bounds and scale to current client pixels.
Pane controls use crisp vector `SVGPath` icons, hover/pressed feedback and keyboard focus while preserving
1-physical-pixel seams everywhere.
JavaFX 25 `StageStyle.EXTENDED` and `HeaderBar` (`HeaderDragType.DRAGGABLE` and single-fire `HeaderButtonType.ICONIFY` / `MAXIMIZE` / `CLOSE` bindings) provide native Windows 10/11 window framing, DWM Snap Layouts on maximize, Aero Snap, and per-monitor DPI transitions directly through OpenJFX Glass without custom Win32 `WNDPROC` subclassing. Narrow windows collapse menus into a compact overflow menu button. Packaged builds include a JDK 25 JEP 483/514 `Fish.aot` AOT cache alongside CDS and parallel JavaFX/AWT bootstrap for fast cold startup.

## Elevation & Depth

Flat surfaces, subtle tonal separation, no decorative shadows. A translucent
drop preview is temporary interaction feedback. Soft glow adds opt-in ink halos;
Prism applies a column-wise hue gradient. Effects are
rasterized into tight opaque native-resolution row tiles with separate
lit/blink-dim caches. Backgrounds and selection are
composited before caching to avoid expensive transparent-image resampling.
Overlapping row margins include neighboring ink so they cannot erase it.
Caches refresh on host/profile/theme/selection/background changes or a
fitted physical-font-size change, not every resize frame. No effect draws non-display
glyphs or replaces reverse-video backgrounds/host attributes.

Flux is an explicitly opt-in flowing text-gradient preset, not animated chrome.
Neutral text carries the rainbow; chromatic host text stays within its hue
family and reverse video keeps its original colors. None and Flux use identical
cached physical-size, per-channel LCD glyph masks, changing only color and never
switching between LCD/grayscale AA or changing glyph weight. The composited
surface is limited to the visible host area; no blur/upscale pass is involved.
One coalescing
50ms clock serves visible connected Flux terminals and stops when none are
eligible, including minimized windows. Host blink, secrecy, selection and
cursor remain independent. None is still the default and immediate stop control.

Text and cursor use the same snapped device-space transform, and `TerminalView`'s
`ImageView` surface snaps `localToScene(0, 0)` to integer device pixels with
`ScrollPaneSkin` bitmap caching disabled so 1px 5250 underlines and LCD glyphs
never blur across fractional-DPI scanlines. `TerminalView` coalesces render
requests onto a single JavaFX frame pulse, caches LCD `GlyphMask`s in a bounded
LRU keyed by `(Font, String)` across screen updates, and double-buffers Java2D
into an offscreen work image before copying completed rows inside
`PixelBuffer.updateBuffer` so `QuantumRenderer` never observes partial frames.
Cell fills/edges disable inherited shape antialiasing; glyph masks retain their LCD coverage.
Dirty cursor painting honors the existing clip, never substitutes a full-screen
repaint. Replace mode defaults to a one-physical-pixel underline; Insert fills
the cell with a contrasting, identically positioned glyph. Outline replace or
always-filled are optional workspace preferences. Hidden/attribute/blink-off
glyphs stay masked inside the filled cursor. These IBM-documented mode-aware
choices are not a verified ACS factory-default claim.

Shortcut names retain native Segoe UI sizing/insets and desktop text hints.
Unicode fallback is derived from the current native field font, not from an
already substituted fallback, so subsequent ordinary typing restores the same
native character spacing. The accepted shortcut manager layout is unchanged.

## Shapes

Rectangular panes and clean flat JavaFX CSS controls. Scale-aware 1-physical-pixel
borders (`Ui.hairline(scale)`) and device-snapped bar/divider hairlines provide
strictly 1-physical-pixel structure at 100%–200% DPI without ornamental chrome.
Scene roots share the corresponding dialog/menu/workspace surface color so
fractional-DPI transitions never reveal an unthemed inner strip.
The optional whole-window perimeter is on by default, independent of active
pane outline/tint, and configured under Settings > Appearance; on Windows 11,
`WindowBorder` drives the native 1px DWM border (`DWMWA_BORDER_COLOR`) so
`StageStyle.EXTENDED` never draws a doubled outer frame.
Native move/resize/snap is handled by OpenJFX `StageStyle.EXTENDED` + `HeaderBar`,
eliminating the legacy Swing/JNI `WM_NCCALCSIZE` maximize/restore perimeter clipping defect.

## Components

Pane headers identify the profile and connection, support dragging and expose
a right-click menu. The close X occupies the far-right header position, outside
the drag target, or a zero-space upper-right overlay when information is hidden.
It is independent of the selected header items and does not overlap Reset.
An invisible, zero-layout-space pane-top drag target at X height supplies the same
edge arrangement / center swap when a header is hidden; controls remain excluded and normal terminal
selection starts below it.
X disconnects and removes the pane, contracting its layout branch;
only the final pane is retained as an empty offline tile. Window
close disconnects that window's sessions; unsaved Settings errors retain their
recovery boundary. An offline tile contains only a
centered preset selector and adjacent arrow Connect icon with tooltip and
accessible name. Collapsed combo values never use selection coloring just
because the combo has focus; focus stays on its border. Newly added panes use
the titlebar's selected profile and connect once; restored panes preserve their
own profiles. No visible A1/A2 IDs.
One subtly tinted active surface spans header, terminal and footer. A square,
one-device-pixel focus outline follows the existing pane boundaries, painting
over divider and titlebar lines and inside the last full pixel of the window
edge, so fractional scaling cannot clip it. It consumes no layout space and
receives no mouse input. The pane-background tint and focus
outline can be disabled independently. OLED
remains true black. Activating a pane never changes its layout or reshows
an already-visible card. A terminal status line reports connection, inhibition,
dimensions and cursor position, with Reset visible only for the core's actual
recoverable input-error state. Header/footer visibility and all existing text
items are workspace preferences. Empty/disabled rows reserve no space.
Without a footer, Reset is a keyboard-reachable, non-focus-stealing corner
overlay opposite the editing cursor. Hidden status errors use temporary notices.
Host-busy/disconnected states never receive a false unlock. Alt+drag/context
menus and keyboard actions remain available when headers are hidden.
While a terminal input error is recoverable, plain Tab and Enter perform Reset
only. After release, the next press resumes normal key handling.
Settings is one visible Edit > Settings action and Ctrl+Comma. Appearance,
General and Updates open topic lists in the settings rail's content area.
Subtle rules frame the topic list and separate its options; never leave a lone bottom rule.
Topic details use a named Back action that restores focus to the originating topic,
with a visible ring for keyboard navigation. Whitespace separates individual
controls within a topic; a faint dotted leader connects a setting's label to its
control when there is room. Rules between rows are reserved for distinct visible sections.
Profiles, Desktop Shortcuts and Keyboard Shortcuts open their editable controls
directly. Theme, terminal palette, font/cursor and pane appearance have separate
topics. Per-profile overrides are edited only in the Profiles workspace.
One shared profile list/form is embedded in Settings and reused by the operational
Profiles dialog. Settings places a single vertical rule between the picker and
the editor, with a centered, full-width New profile action below the list.
Only genuinely optional host/device/code-page/Kerberos identity
fields live under Advanced. Username/password controls appear only in the proper
mode. Labels and mnemonics accompany controls. Owned forms, confirmations and errors
share custom draggable chrome, Escape dismissal and icon-free content. System Request
has no prompt: the key sends the request with no option, at once.
Valid Settings edits apply and persist after a short coalescing pause; Saved
acknowledges the disk write, while invalid, stale and failed states stay visible
with repair/reload/retry controls. Close keeps saved edits; invalid/explicit
unsaved buffers cannot silently disappear. New profiles, password-store changes,
destructive actions and file exports retain explicit boundaries. Immediate
selectors do not gain transaction buttons. Profile credential work stays asynchronous.
Custom window controls retain visible keyboard focus. Native Alt+Space is not
shadowed by a second popup; Ctrl+Alt+Space exposes the dark window menu.
The Commands window is removed. A single registry backs menus, terminal context
menus and shortcuts; disabled actions remain disabled and modal focus isolates
host input. Former Commands chords are retired no-ops until explicitly reassigned.
Every app/host action is
listed in the global shortcut editor, with recording, unbind/default controls,
atomic conflict rejection and format-15 exact, multiline persistence. Window-scoped dispatch
precedes Swing traversal/host input, so Ctrl+Tab works without taking keys in
owned dialogs. Older per-profile definitions migrate globally with exact
conflict archives; retired Settings routes migrate to the canonical action,
preserving original lists. Menu labels show one primary available chord; the
inline editor shows all bindings, exact-location recording and recoverable conflicts.
Edit contains clipboard operations; Inserts groups sign-on helpers, field/screen
host inserts and the complete chooser. Pane actions have no one-child cascades.
Help > Tutorials contains six event-driven, modeless real-control guides.
A guide card sits beside the highlighted production control, in the Fish window
where the user is working. It follows open menu rows, compact submenus, list
popups and Settings categories without moving focus. On a cramped window the
card can sit beside its owner; it never uses global always-on-top.
Next advances without performing the highlighted action and becomes Finish on the last
step. The title-bar X ends the guide. Opening/replaying a guide never connects,
creates a profile or saves credentials.
Updates embeds the shared safe offline Markdown renderer, with explicit safe
links and no automatic image/resource/code loading.

The rightmost action group pairs one 160px profile selector with a single plus;
narrow chrome shrinks the selector before sacrificing drag space/native controls.
The selector and plus share one resting surface, lighter on dark chrome and darker on
light chrome (at least 1.15:1 against the closest corner). Their focus outline shares
the single-pixel join. Top-level application menus open at the chrome dividing line.
The actual combo retains keyboard selection, an accessible name and its dropdown.
Selection is harmless; plus adds and asynchronously connects that exact profile.
Only a lone never-used offline tile is reused. Explicit New window and saved
recipes also connect once, independently of the ordinary-startup preference.
Disconnect/failure never retries itself. Offline panes retain a small accessible
Reconnect control, not a connection wizard.

Settings > Desktop Shortcuts exports the current window to the Windows Desktop and
manages its named shortcuts. Rename, replace, delete and Windows sign-in
operate on the selected Fish shortcut; unrelated links must not be changed.
Recipes retain stable IDs, bounded geometry and fit/zoom; screen contents and
secrets are excluded. Export uses native Windows Shell links and the real
Fish.exe target. Each link launches a new independent ordinary window.
The desktop-shortcut guide follows the Settings navigation and export controls;
showing, replaying or skipping it never writes a file or launches a window.
Keyboard Shortcuts pairs concise valid single/modifier examples with a searchable
Allowed keys and actions reference derived from KeyChord and the action catalog.
Reference navigation selects an editor row without assigning a key; complete
conflict-free binding edits apply and persist automatically.
One binding is called a key combination everywhere a person reads it. Adding one is a
single step: Record key combination opens a small window whose capture area fills it,
the next key press or wheel turn anywhere in that window is the combination, it is shown
whole with a line saying which action has it now, and Add assigns it and saves. While
the recorder is waiting it takes Tab, Enter and Escape as keys to record; once it holds
a combination they are the window's again. There is no second confirmation in Settings.

Printing is a page of text, not a picture of the window. A pane hands over only the
cells it displays, with their color index and underline, column-separator and reverse
marks; non-display cells are spaces. fish.print lays those grids out in points with no
printer and no toolkit (PrintLayout), paints them (PagePainter) and only then meets
Windows (WindowsSpooler, behind the Spooler interface that fixtures replace). The paper
is never filled: monochrome is black, color is the pane's light-background palette
darkened to 4.5:1 on white, and reverse video is an outline around its area. Defaults
are monochrome, portrait, top left, one pane per page; the print window is Settings
rows beside a live preview of the exact page, and nothing is sent before Print. The
choices last for the session and are not persisted. Kiosk mode has no printing.
A recoverable input error is cleared by Tab, Enter or Reset; Tab alone then moves one
field forward, as a 5250 display does, and only when the host is not busy.

Directional header targets and shaded pre-drop results follow familiar editor
docking conventions, constrained to Fish's confirmed simple eight-pane family rather
than unrestricted nesting:
https://code.visualstudio.com/docs/editing/getting-started/userinterface and
https://learn.microsoft.com/en-us/visualstudio/ide/customizing-window-layouts-in-visual-studio?view=visualstudio#dock-windows .
Saved/error visibility, conventional direction mappings, refused invalid targets,
recognition and arrangement undo apply the relevant Nielsen heuristics; autosave
alone is not a claim to satisfy all ten.

This task-based topology follows recognition-over-recall and conventional direct
settings navigation rather than progressive disclosure of everyday controls:
https://www.nngroup.com/articles/ten-usability-heuristics/ and
https://learn.microsoft.com/en-us/windows/apps/design/app-settings/guidelines-for-app-settings .
Shared native-font antialiasing applies to control labels, menus and buttons;
mnemonic underlines appear on Alt/menu activation rather than persistently.
The offline quick guide starts with connecting, then covers the terminal, panes,
shortcuts and updates. Help's keyboard reference opens the searchable list of
current key assignments instead of showing a second, static list.
The compact terminal clipboard popup and Edit menu share those same guarded
Copy/Paste actions, preserve the selection on right-click, report clipboard
errors, and return focus to the terminal without taking host Ctrl+C/V or F-keys.
A workspace has one active pane or chrome context menu. A new right-click replaces
it; Escape, a click outside it, or a change of focus dismisses it.

## Painting and resize

Every terminal paint explicitly clears its clipped background. An opaque bare
Swing component cannot rely on a UI delegate to do this. Regular-weight glyph
runs and their fixed physical-cell positions are cached until host/input state
or fitted physical font size changes; repainting never scales cached default
text. Idle cursor blinking repaints its
small region unless host blinking text requires a full terminal redraw.

## Do's and Don'ts

Windows setup and updates always use the light coastline, independent of the
Windows or Fish theme. Water starts beneath
the copy; the large Fish mark is cut into sand on the right. As work advances,
the mark thickens from nose to tail, remaining visible beneath the moving tide.
Text has a one-pixel contrasting shadow; high contrast uses black on white without decoration.
Seafoam water shades into periwinkle; apricot sand warms to peach-pink. Soft
caustic lines belong to the water, not the sand. Interactive Fish startup uses a
rounded frame and gently refracts the water while keeping the opening shoreline
in place. Three inset dots pulse in sequence, with no visible title. The banner
takes no focus and yields to the first workspace or recovery prompt without a
minimum display time. Setup, update and startup fade out for 125 ms without
blocking Fish launch. Reduced motion disables movement and fades; high contrast
uses three solid black dots on white for startup.
Only verified success submerges the whole window. The final frame holds briefly
before setup closes or opens Fish. Reduced motion keeps the same states without
the moving waves; errors and restart notices stay open.

- Keep host function keys distinct from Ctrl+Alt application shortcuts.
- Show focused terminals and docking targets without obscuring host text.
- Keep hidden host data hidden in rendering and clipboard output.
- Do not replace a disconnected terminal with decorative demo content.
- Do not change host dimensions to make a pane fit.
- Do not enable effects by default or use them to conceal protocol limitations.
