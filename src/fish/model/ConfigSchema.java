package fish.model;

import java.util.*;

/** Typed catalog for the string entries in the canonical XML properties format. */
public final class ConfigSchema {
    private ConfigSchema() {}
    private static Map<String,Object> field(String type,Object value,String constraints) {
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("type",type); result.put("default",value); result.put("constraints",constraints);
        return result;
    }
    private static Map<String,Object> enumeration(Object value,List<?> allowed) {
        Map<String,Object> result=field("enum",value,"Exact case-sensitive value.");
        result.put("values",allowed); return result;
    }
    public static Map<String,Object> catalog() {
        Map<String,Object> root=new LinkedHashMap<>(), fields=new LinkedHashMap<>(), profile=new LinkedHashMap<>(), theme=new LinkedHashMap<>();
        root.put("format","Fish XML properties configuration");
        root.put("catalogVersion",12); root.put("workspaceVersion",StateStore.VERSION);
        root.put("freshWorkspaceProfile",Map.of("host","10.1.2.3","port",23,"authentication","KERBEROS",
                "kerberosServer","","auto",false,"remember",false,"loginSource","","connectOnStartup",true));
        root.put("newPasswordProfilePreferences",Map.of("auto",true,"remember",true,"password","Never created, copied or supplied automatically."));
        root.put("storage","All values are XML strings; types below describe their logical values. Use export, edit, validate, apply.");
        root.put("maxBytes",StateStore.MAX_BYTES); root.put("unknownKeys","Rejected without writing. Future workspace versions are rejected, never downgraded.");
        root.put("metadata",Map.of("config.format",enumeration("1",List.of("1")),
                "config.baseRevision",field("sha256-or-absent",null,"Required export revision; never edit it. Apply/validate require a matching, closed workspace.")));
        fields.put("version",enumeration(StateStore.VERSION,List.of(StateStore.VERSION)));
        fields.put("profiles",field("comma-separated-uuid-list",null,"Ordered, nonempty, unique saved profile IDs; no passwords."));
        fields.put("layout",field("layout",null,"1-8 unique pane IDs referencing listed profiles; bounded Fish shape. See layoutGrammar."));
        fields.put("lastProfile",field("uuid",null,"Must be a listed profile ID."));
        fields.put("addProfile",field("uuid",null,"This window's titlebar profile selection; must be a listed ID. Old formats initialize it from lastProfile. Selecting alone does not connect."));
        fields.put("savedLayouts",field("comma-separated-uuid-list","","Ordered, unique stable named-layout IDs, at most 64. Empty means none. Names must be unique ignoring case."));
        fields.put("selectedLayout",field("uuid-or-empty","","Empty or an ID from savedLayouts; management selection only, not a launch instruction."));
        fields.put("width",field("integer",1360,"330..10000 logical pixels in stored state. Restored/programmatic windows clamp to actual titlebar/pane control minimums."));
        fields.put("height",field("integer",850,"260..10000 logical pixels in stored state; live pane and titlebar minimums also apply."));
        fields.put("windows",field("integer",0,"Additional independent windows; 0..20000. Total configuration remains at most 2 MB. Primary window uses layout/width/height/lastProfile."));
        fields.put("appTheme",enumeration("System",Arrays.stream(AppTheme.values()).map(Enum::name).toList()));
        fields.put("highlightActive",field("boolean",true,"true or false; independent active-pane tint."));
        fields.put("connectOnStartup",field("boolean",true,"Ordinary restored-window startup only. New/factory default on; existing off stays off. Explicit Add, New window, Restore profile layout and --layout connect their intended panes once asynchronously even when off. No automatic retries after failure/disconnect; incomplete login stays offline with Reconnect guidance. Kerberos still requires IBM i/domain setup."));
        fields.put("skipQueueNotice",field("boolean",true,"Experimental: press Enter once per connection for the specific English message-queue-in-use notice. Other program messages are not skipped."));
        fields.put("autoResetTypingErrors",field("boolean",false,"Recover from local 5250 operator errors without submitting or retrying the rejected input. A paste stops at the first rejection. Host errors are not reset."));
        fields.put("clickableFunctionKeys",field("boolean",true,"Show experimental mouse targets on standalone F1-F24 labels in visible, protected host text."));
        fields.put("acsStylePaste",field("boolean",false,"Overlay clipboard text onto visible input fields within each source row instead of typing it sequentially."));
        fields.put("keyboardBuffering",field("boolean",true,"Keep terminal keystrokes in memory while the host is busy and replay them when it requests input."));
        fields.put("doubleClickEnter",field("boolean",false,"Double-click a terminal cell to position the cursor and send Enter when the host is ready."));
        fields.put("clickableLinks",field("boolean",true,"Underline http, https and www addresses in host text under the pointer and open a clicked one in the default browser."));
        fields.put("repairWarnings",field("boolean",true,"Show a notice when the workspace had missing or unreadable entries on opening and their defaults were used. The original file is kept beside it either way."));
        fields.put("startup.layout",field("uuid-or-empty","","Target saved Desktop shortcut layout for the default Fish shortcut. Empty, stale or missing links restore the last session. Explicit --layout and updater handoffs are unaffected."));
        fields.put("updates.startup",field("boolean",true,"Bounded nonblocking check for a newer release: on GitHub, or in updates.folder when that is set. Errors stay quiet on startup. Download/install always requires explicit consent."));
        fields.put("updates.startupPatches",field("boolean",false,"Include newer releases with the same major and minor number in startup checks. When false, startup checks only find a newer minor or major version. Manual checks always include patches in the configured channel."));
        fields.put("updates.channel",enumeration("PREVIEW_PATCHES",Arrays.stream(UpdateSettings.Channel.values()).map(Enum::name).toList()));
        fields.put("updates.folder",field("folder-path-or-empty","","Empty: updates come from GitHub releases. Otherwise the full path of an update folder (C:\\Updates or \\\\server\\share\\Updates) holding one folder per version, each with that version's setup program and release.json. Fish then looks only there and never falls back to GitHub. Omitted from the file when empty."));
        fields.put("updates.ignoredVersion",field("numeric-version-or-empty","","Exact X.Y.Z hidden only from startup notices. Manual checks ignore this preference."));
        fields.put("appearance.outline",field("boolean",true,"Contrasting inset outline identifies the active pane in the focused window. Shared internal edges keep one owner."));
        fields.put("appearance.windowOutline",field("boolean",true,"true or false; optional 1px whole-window perimeter outline."));
        fields.put("appearance.reducedMotion",field("boolean",false,"true or false; disables subtle UI micro-animations and pauses animated terminal text effects."));
        fields.put("appearance.flatThemes",field("string","","Optional comma-separated application theme names with surface gradients turned off. Empty enables gradients for all themes."));
        fields.put("appearance.cursorStyle",enumeration("OUTLINE",Arrays.stream(Appearance.CursorStyle.values()).map(Enum::name).toList()));
        fields.put("appearance.faintCursor",field("boolean",true,"Keep the cursor faintly visible between blinks when the terminal cursor is otherwise visible."));
        fields.put("appearance.terminalPalette",field("palette-or-rgb",Profile.DEFAULT_PALETTE,"Default terminal text colors for inheriting profiles. Built-in palette name or #RRGGBB custom primary color."));
        root.put("cursorStyles",Map.of("IBM","Underline in replace mode; filled block in Insert. IBM-documented mode-aware style.",
                "OUTLINE","Outline in replace mode; filled block in Insert (default).","FILLED","Filled block in both modes."));
        fields.put("appearance.selected",field("text","","Empty for builtin appTheme, otherwise exact custom theme name."));
        fields.put("appearance.themes",field("integer",0,"0..32; all theme indices 0 through count-1 must be complete."));
        fields.put("appearance.retired",field("newline-separated-strokes","ctrl alt K","Former reserved shortcuts; only valid non-typing application strokes."));
        fields.put("font.family",field("text","Automatic","Automatic or an installed fixed-width family. Local file takes precedence."));
        fields.put("font.file",field("local-font-path","","Empty or a local TTF/OTF path readable on this machine; only its path, never font bytes, is exported."));
        fields.put("tutorial.status",enumeration("NEW",Arrays.stream(StateStore.Tutorial.values()).map(Enum::name).toList()));
        String[] flags={"header","footer","profile","connection","host","device","status","dimensions","cursor","insert","footerDevice"};
        Appearance.PaneInfo info=Appearance.PaneInfo.defaults();
        boolean[] defaults={info.header(),info.footer(),info.profile(),false,info.host(),false,info.status(),info.dimensions(),info.cursor(),info.insert(),info.device()};
        for (int i=0;i<flags.length;i++) fields.put("info."+flags[i],field("boolean",defaults[i],
                flags[i].equals("connection") || flags[i].equals("device")
                        ? "Retired in 0.11 and written false; the footer's status and info.footerDevice show these once. true in an older file is read as info.footerDevice for device and ignored for connection."
                        : flags[i].equals("footerDevice") ? "true or false; the device name in the footer: the name the host assigned, or the requested name until it does."
                        : "true or false; hidden/empty information rows reserve no band."));
        profile.put("name",field("text",Profile.DEFAULT_NAME,"1..80 characters; display name, not identity."));
        profile.put("host",field("hostname-or-ip","10.1.2.3","0..253 characters, no whitespace/control characters. Empty is offline/unconfigured. New-profile default only; existing hosts are unchanged."));
        profile.put("port",field("integer",23,"1..65535; plain TN5250 TCP only."));
        profile.put("authentication",enumeration("KERBEROS",Arrays.stream(Profile.Authentication.values()).map(Enum::name).toList()));
        profile.put("kerberosServer",field("dns-name-or-empty","","Optional fully qualified DNS service identity, not an IP/realm/SPN; normalized lowercase. Kerberos SPN is krbsvr400/{DNS}. Blank uses a fully qualified host, or reverse DNS with forward confirmation for an IP. Windows chooses realm; no NTLM/password fallback."));
        profile.put("device",field("ibmi-name","","Empty or [A-Z#$@][A-Z0-9_#$@]{0,9}; canonicalized uppercase."));
        profile.put("username",field("ibmi-name","","Same naming rule as device. Blank when loginSource is set. Ignored for KERBEROS (Windows identity/EIM supplies the user)."));
        profile.put("auto",field("boolean",false,"False in the default KERBEROS profile; must also be false for linked profiles. New independent PASSWORD profiles default true; the editor initializes it once on first switch from Kerberos, then preserves choices. Existing PASSWORD off choices are unchanged. Username required for automatic sign-in, not manual sign-in."));
        profile.put("remember",field("boolean",false,"False for KERBEROS and linked profiles. New independent PASSWORD profiles default true; existing explicit off choices remain off. Configuration never touches OS credentials, creates passwords, or acquires tickets."));
        profile.put("loginSource",field("uuid-or-empty","","PASSWORD only: explicit independent PASSWORD source with username and remember=true for THIS target host. No self references, chains or cycles. KERBEROS must be empty; Windows identity is used directly."));
        profile.put("codePage",enumeration("37",Profile.CODE_PAGES));
        profile.put("theme",field("palette-or-rgb-or-default",Profile.INHERIT_PALETTE,"Default inherits appearance.terminalPalette. An exact built-in palette name ("+String.join(", ",Profile.THEMES)+") or #RRGGBB is an explicit override (normalized uppercase; secondary IBM 5250 slots auto-adjust for contrast and hue separation)."));
        profile.put("effect",enumeration("None",Profile.EFFECTS));
        profile.put("zoom",field("number",1,"Finite 0.5..3; existing fit/manual behavior retained."));
        profile.put("layout",field("layout-or-empty","","Empty or saved bounded layout; every profile ID must exist."));
        theme.put("name",field("text",null,"1..64 printable characters; names unique ignoring case."));
        ColorTheme colors=ColorTheme.builtin(AppTheme.System);
        for (ColorRole role:ColorRole.values())
            theme.put(role.name(),field("rgb",String.format("#%06X",colors.rgb(role)),"Exactly six RGB hex digits, optionally prefixed #. Complete theme required."));
        root.put("properties",fields); root.put("profilePrefix","profile.{uuid}."); root.put("profileFields",profile);
        root.put("themePrefix","appearance.theme.{zero-based-index}."); root.put("themeFields",theme);
        root.put("windowPrefix","window.{zero-based-index}.");
        root.put("windowFields",Map.of("layout",fields.get("layout"),"width",fields.get("width"),"height",fields.get("height"),
                "lastProfile",fields.get("lastProfile"),"addProfile",fields.get("addProfile")));
        root.put("displayPrefix","pane.{pane-uuid}. or window.{index}.pane.{pane-uuid}.");
        root.put("displayFields",Map.of("fit",field("boolean",true,"Optional paired fit/zoom entries for a pane in the corresponding window; both or neither. fit=true means 100% (auto) fit to pane. No screen data."),
                "zoom",field("number",1,"Finite 0.5..3; captured per-pane relative zoom factor (1.0 = 100% auto fit to pane size).")));
        root.put("savedLayoutPrefix","savedLayout.{listed-layout-uuid}.");
        root.put("savedLayoutFields",Map.of("version",enumeration("3",List.of("3")),
                "name",field("text",null,"1..80 printable characters; unique ignoring case. Rename retains UUID/shortcuts."),
                "layout",fields.get("layout"),"width",fields.get("width"),"height",fields.get("height"),
                "lastProfile",fields.get("lastProfile"),"addProfile",fields.get("addProfile"),
                "placement",field("windows-placement",null,"Optional native monitor, DPI, window mode and physical pixel rectangles captured by Fish. Missing placement keeps legacy window sizing."),
                "autostart",field("boolean",false,"When true, Fish maintains a Windows Startup shortcut launching this saved layout automatically at sign-in.")));
        root.put("savedLayoutDisplayPrefix","savedLayout.{listed-layout-uuid}.pane.{pane-uuid}.");
        root.put("savedLayoutDisplayFields",Map.of("fit",field("boolean",true,"Required for every pane in this recipe; no extra pane IDs."),
                "zoom",field("number",1,"Required finite 0.5..3 relative to pane size; no terminal contents, credentials or authenticated state.")));
        root.put("savedLayoutLaunch","Fish.exe --layout UUID [--data-dir DIRECTORY]. Exactly one new ordinary window with rekeyed fresh sessions; never filenames, names, hosts or executable configuration. Missing/deleted IDs fail explicitly. Exported .lnk retains the executable path and explicit data directory; moving portable Fish breaks its old target. Cold shortcut launches retain previous window restoration without opening it; saved collection appends the shortcut window for the next ordinary cold launch. Named recipes change only on explicit Update, not moving dividers.");
        root.put("shortcutPrefix","binding.{exact-action-title}");
        root.put("themeCompatibility","Dark uses the existing Charcoal appTheme and flatThemes ID. Saved Theme: Charcoal shortcuts are read as Theme: Dark.");
        root.put("shortcutValue","Newline-separated exact pressed chords or mouse wheel directions (SCROLL+ / SCROLL-, also accepted as scroll + / scroll -), or empty to unbind that action. Modifiers ctrl, shift, alt, altGraph; Java key names. ENTER is standard; ENTER@numpad (alias NUMPAD_ENTER) is keypad. Optional @standard/@numpad/@left/@right/@unknown action-key location; modifier sides are not distinguished. Explicit entries, even equal to defaults, stay explicit.");
        root.put("supportedKeys",KeyChord.supportedKeys());
        root.put("actions",Shortcuts.commands().stream().filter(c -> !Shortcuts.SETTINGS_ALIASES.contains(c.title())).map(c -> {
            Map<String,Object> data=new LinkedHashMap<>();
            data.put("title",c.title()); data.put("default",KeyBindings.defaultText(c.title())); data.put("hostAction",c.host()==null ? null : c.host().name()); return data;
        }).toList());
        root.put("keyUnbinding",Map.of("property","binding."+KeyBindings.UNBOUND,"value","Newline-separated exact chords disabled only in terminals; empty removes these per-key suppressions."));
        root.put("keyRules","All bindings are application-wide. Custom keys replace their default owners; two explicit owners, duplicate equivalent keys, OS chords and unmodified typing keys for Fish actions are rejected. Host actions only dispatch in terminals; dialog text editing/IME are not intercepted. Unknown-location events use an explicit @unknown binding or standard fallback only.");
        root.put("keyboardRecoveryPrefix","keyboard.legacy.");
        root.put("keyboardRecoveryFields",Map.of("report","Retained actionable conflict report; at most 100000 characters.",
                "binding.{old-settings-action-title}","Original format-12 exact multiline list or empty; recovery only, never dispatched.",
                "shortcut.{old-action-title}","Original single Swing stroke or empty.",
                "profile.{uuid}.name","Original profile display name; independent of current/deleted profiles.",
                "profile.{uuid}.key.{old-Swing-stroke}","Original host mnemonic or empty. Recovery only, never dispatched."));
        root.put("keyboardMigration","Formats 1-11 migrate exact keys as before. Format 12 preserves exact key locations, multiline lists and recovery, then merges old settings action bindings into Settings...; originals remain under keyboard.legacy.binding.*. Explicit unbinding and other custom key owners are preserved. Profile key.*, shortcut.* and live old settings action bindings are rejected in formats 13-17.");
        root.put("windowMigration","Back up workspace.xml with ALL Fish windows closed before Fish 0.10.4 beta. Format 21 / recipe 3 adds per-layout autostart (savedLayout.{uuid}.autostart), pane-size-relative per-pane zoom (100% auto fit), and per-profile #RRGGBB custom primary colors with automatic IBM 5250 palette synthesis, retaining simple pane families, cursor preferences, and appearance.reducedMotion. Formats through 20 import without resetting preferences; through 17 gain IBM cursor. Unsupported format 1-16 geometry or extreme ratios normalize with a notice, retaining every pane/profile ID, saved-layout ID and display setting. Already supported shapes with reasonable intentional ratios remain; format-17/current invalid geometry is rejected. Do not relabel. Downgrade to Fish 0.8.0 or earlier requires the matching backup.");
        root.put("startupRecovery","Unreadable/unsupported workspaces offer Exit, bounded explicit Retry and confirmed factory recovery under the exclusive workspace lock. Recovery first preserves the exact original workspace-recovery-UUID.xml; credentials/fonts/other files stay untouched. A future version may require upgrading Fish, not resetting.");
        root.put("settingsPersistence","Valid discrete settings apply in the interaction before coalesced asynchronous disk writes. Typing validates after a short pause; incomplete/conflicting groups remain editable. Saved acknowledges the current generation's disk write; failures retain Retry recovery. Creation/credentials/destruction/exports stay explicit.");
        root.put("layoutGrammar",Map.of("leaf","L|{pane-uuid}|{profile-uuid}","split","H|{ratio}|{first}|{second} or V|{ratio}|{first}|{second}",
                "ratio","Finite 0.05..0.95 at parse time; current layouts also require each pane's normalized width and height at least 60% of its balanced share. Structural changes reset balanced ratios. Three-strip root ratio measures its first share after both divider widths are excluded.",
                "shape","1 full; 2 equal-default halves, H or V; 3 equal-default rows/columns (first leaf then same-axis pair), or a half beside an opposite-axis pair, mirrored/rotated; 4 quadrants or a side beside three perpendicular strips; 5-8 quadrants each splitting at most once into two. A quadrant grid has opposite-axis pairs under its root; each of four quadrant children is a leaf or one leaf pair. No deeper nesting. Centers swap. Whole-window edges arrange 2-4 panes. Quadrant edges fill available half-slots or swap/reorient existing slots without subdivision. UI drops require at least 70x70 logical pixels per pane."));
        root.put("settingsEditing","Valid Settings edits apply immediately after a short coalescing pause and persist through the existing exclusive/revision-checked writer. Saved acknowledges disk success. Invalid partial groups retain their previous usable state; stale edits require reload, failed saves retain Retry. New profiles, password-store operations, destructive actions and file exports require explicit actions. No setting edit connects a session.");
        root.put("semantics","Full snapshots, not partial resets. Apply only while Fish is closed, with matching revision and exclusive workspace.lock. Configuration apply performs no connections/transactions/credential operations. Normal startup follows the saved startup preference; only new/factory workspaces default on.");
        return root;
    }
    public static String document() { return json(catalog(),0,true)+"\n"; }
    public static String json(Object value) { return json(value,0,false); }
    private static String json(Object value,int depth,boolean pretty) {
        if (value==null) return "null";
        if (value instanceof Boolean || value instanceof Number) return value.toString();
        if (value instanceof Map<?,?> map) {
            List<String> entries=new ArrayList<>();
            map.entrySet().stream().sorted(Comparator.comparing(e -> e.getKey().toString())).forEach(e ->
                    entries.add(json(e.getKey().toString())+(pretty ? ": " : ":")+json(e.getValue(),depth+1,pretty)));
            return container("{","}",entries,depth,pretty);
        }
        if (value instanceof Collection<?> list)
            return container("[","]",list.stream().map(v -> json(v,depth+1,pretty)).toList(),depth,pretty);
        StringBuilder text=new StringBuilder("\"");
        for (char c:value.toString().toCharArray()) {
            switch (c) {
                case '"' -> text.append("\\\"");
                case '\\' -> text.append("\\\\");
                case '\n' -> text.append("\\n");
                case '\r' -> text.append("\\r");
                case '\t' -> text.append("\\t");
                default -> { if (c<32) text.append(String.format("\\u%04x",(int)c)); else text.append(c); }
            }
        }
        return text.append('"').toString();
    }
    private static String container(String start,String end,List<String> items,int depth,boolean pretty) {
        if (!pretty || items.isEmpty()) return start+String.join(",",items)+end;
        String indent="  ".repeat(depth+1);
        return start+"\n"+indent+String.join(",\n"+indent,items)+"\n"+"  ".repeat(depth)+end;
    }
}
